// Shiny's own USB audio output: isochronous transfers straight to a USB Audio Class DAC, through the
// usbfs file descriptor Android hands over (UsbDeviceConnection), past Android's audio entirely.
//
// One thread keeps a few transfers in flight. Each is filled from a ring the player writes into; what the
// ring doesn't have is silence (and isn't counted as played). With an asynchronous DAC, its feedback
// endpoint says how many frames it wants per packet, and that is what it gets.

#include <jni.h>
#include <linux/usbdevice_fs.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>
#include <android/log.h>

#define TAG "ShinyUsb"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define NURB 6

typedef struct {
    int fd, ep, maxPacket, packets, frameBytes;
    uint32_t nominal;               // frames per packet, 16.16
    _Atomic uint32_t fb;            // frames per packet from the DAC's feedback, 16.16; 0 for none yet
    int fbEp, fbPacket, highSpeed, mfPerPacket;
    uint8_t *ring;
    size_t ringSize;
    _Atomic uint64_t head, tail;    // bytes ever written / read
    _Atomic uint64_t flushTo;       // a flush asked for: drop what was written before this
    _Atomic int flushAsked, flushDone;
    _Atomic int playing, running, error;
    _Atomic int64_t frames;         // frames of the ring's audio the DAC has taken
    _Atomic int64_t underruns;
    uint32_t acc;
    pthread_t thread;
    struct usbdevfs_urb *urb[NURB];
    uint8_t *buf[NURB];
    int64_t urbFrames[NURB];
    struct usbdevfs_urb *fbUrb;
    uint8_t fbBuf[16];
    int outstanding;
} Stream;

static struct usbdevfs_urb *newUrb(int packets) {
    return calloc(1, sizeof(struct usbdevfs_urb) + packets * sizeof(struct usbdevfs_iso_packet_desc));
}

/** The frames per packet now: the DAC's word where it gave one, else the nominal rate. */
static uint32_t perPacket(Stream *s) {
    uint32_t f = atomic_load(&s->fb);
    return f ? f : s->nominal;
}

static void fill(Stream *s, int k) {
    struct usbdevfs_urb *u = s->urb[k];
    uint8_t *out = s->buf[k];
    int playing = atomic_load(&s->playing);
    uint64_t tail = atomic_load(&s->tail);
    uint64_t head = atomic_load(&s->head);
    int64_t taken = 0;
    int total = 0;
    uint32_t pp = perPacket(s);
    for (int i = 0; i < s->packets; i++) {
        s->acc += pp;
        int frames = (int)(s->acc >> 16);
        s->acc &= 0xFFFF;
        int bytes = frames * s->frameBytes;
        if (bytes > s->maxPacket) bytes = (s->maxPacket / s->frameBytes) * s->frameBytes;
        int have = playing ? (int)((head - tail) < (uint64_t)bytes ? (head - tail) : (uint64_t)bytes) : 0;
        have -= have % s->frameBytes;
        int copied = 0;
        while (copied < have) {
            size_t at = (size_t)((tail + copied) % s->ringSize);
            size_t run = s->ringSize - at;
            if (run > (size_t)(have - copied)) run = (size_t)(have - copied);
            memcpy(out + total + copied, s->ring + at, run);
            copied += (int)run;
        }
        if (have < bytes) {
            memset(out + total + have, 0, (size_t)(bytes - have));
            if (playing) atomic_fetch_add(&s->underruns, 1);
        }
        tail += (uint64_t)have;
        taken += have / s->frameBytes;
        u->iso_frame_desc[i].length = (unsigned)bytes;
        u->iso_frame_desc[i].actual_length = 0;
        u->iso_frame_desc[i].status = 0;
        total += bytes;
    }
    atomic_store(&s->tail, tail);
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->endpoint = (unsigned char)s->ep;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->buffer = out;
    u->buffer_length = total;
    u->actual_length = 0;
    u->start_frame = 0;
    u->number_of_packets = s->packets;
    u->error_count = 0;
    u->signr = 0;
    u->usercontext = (void *)(intptr_t)k;
    s->urbFrames[k] = taken;
}

static int submit(Stream *s, struct usbdevfs_urb *u) {
    if (ioctl(s->fd, USBDEVFS_SUBMITURB, u) < 0) return -errno;
    s->outstanding++;
    return 0;
}

static void prepareFeedback(Stream *s) {
    struct usbdevfs_urb *u = s->fbUrb;
    memset(u, 0, sizeof(struct usbdevfs_urb) + sizeof(struct usbdevfs_iso_packet_desc));
    u->type = USBDEVFS_URB_TYPE_ISO;
    u->endpoint = (unsigned char)s->fbEp;
    u->flags = USBDEVFS_URB_ISO_ASAP;
    u->buffer = s->fbBuf;
    int len = s->fbPacket > (int)sizeof(s->fbBuf) ? (int)sizeof(s->fbBuf) : s->fbPacket;
    u->buffer_length = len;
    u->number_of_packets = 1;
    u->iso_frame_desc[0].length = (unsigned)len;
    u->usercontext = (void *)(intptr_t)-1;
}

/** Reads the DAC's feedback: 10.14 per 1 ms frame (full speed) or 16.16 per microframe (high speed). */
static void takeFeedback(Stream *s) {
    int got = (int)s->fbUrb->iso_frame_desc[0].actual_length;
    if (got < 3) return;
    uint32_t v = s->fbBuf[0] | (s->fbBuf[1] << 8) | (s->fbBuf[2] << 16) | (got >= 4 ? ((uint32_t)s->fbBuf[3] << 24) : 0);
    uint64_t a, b;
    if (s->highSpeed) {
        a = (uint64_t)v * (uint64_t)s->mfPerPacket;                     // 16.16 per microframe
        b = ((uint64_t)(v & 0xFFFFFF) << 2) * (uint64_t)s->mfPerPacket / 8; // some send full speed's form
    } else {
        a = (uint64_t)(v & 0xFFFFFF) << 2;                              // 10.14 to 16.16
        b = (uint64_t)v;
    }
    uint64_t n = s->nominal;
    uint64_t lo = n - n / 8, hi = n + n / 8;
    if (a >= lo && a <= hi) atomic_store(&s->fb, (uint32_t)a);
    else if (b >= lo && b <= hi) atomic_store(&s->fb, (uint32_t)b);
}

static void *run(void *arg) {
    Stream *s = arg;
    setpriority(PRIO_PROCESS, 0, -19);
    for (int k = 0; k < NURB; k++) {
        fill(s, k);
        int r = submit(s, s->urb[k]);
        if (r < 0) { atomic_store(&s->error, -r); LOGI("submit %d failed: %d", k, -r); break; }
    }
    if (s->fbEp && !atomic_load(&s->error)) {
        prepareFeedback(s);
        if (submit(s, s->fbUrb) < 0) s->fbEp = 0;
    }
    while (s->outstanding > 0) {
        struct usbdevfs_urb *u = NULL;
        if (ioctl(s->fd, USBDEVFS_REAPURB, &u) < 0) {
            if (errno == EINTR) continue;
            atomic_store(&s->error, errno);
            LOGI("reap failed: %d", errno);
            break;
        }
        s->outstanding--;
        int running = atomic_load(&s->running) && !atomic_load(&s->error);
        if (atomic_load(&s->flushAsked)) {
            atomic_store(&s->tail, atomic_load(&s->flushTo));
            for (int k = 0; k < NURB; k++) s->urbFrames[k] = 0;
            atomic_store(&s->frames, 0);
            atomic_store(&s->flushAsked, 0);
            atomic_fetch_add(&s->flushDone, 1);
        }
        intptr_t k = (intptr_t)u->usercontext;
        if (k < 0) {
            if (u->status == 0) takeFeedback(s);
            if (running) { prepareFeedback(s); if (submit(s, s->fbUrb) < 0) s->fbEp = 0; }
            continue;
        }
        if (u->status != 0 && u->status != -EXDEV) {
            if (u->status == -ENODEV || u->status == -ESHUTDOWN) { atomic_store(&s->error, -u->status); running = 0; }
        }
        atomic_fetch_add(&s->frames, s->urbFrames[k]);
        s->urbFrames[k] = 0;
        if (!running) continue;
        fill(s, (int)k);
        int r = submit(s, s->urb[k]);
        if (r < 0) { atomic_store(&s->error, -r); LOGI("resubmit failed: %d", -r); }
    }
    // Whatever is still out is taken back before the buffers go.
    for (int k = 0; k < NURB; k++) ioctl(s->fd, USBDEVFS_DISCARDURB, s->urb[k]);
    if (s->fbEp) ioctl(s->fd, USBDEVFS_DISCARDURB, s->fbUrb);
    while (s->outstanding > 0) {
        struct usbdevfs_urb *u = NULL;
        if (ioctl(s->fd, USBDEVFS_REAPURB, &u) < 0) { if (errno == EINTR) continue; break; }
        s->outstanding--;
    }
    return NULL;
}

#define FN(name) Java_app_aether_player_UsbNative_##name

JNIEXPORT jint JNICALL FN(speed)(JNIEnv *env, jobject thiz, jint fd) {
    int r = ioctl(fd, USBDEVFS_GET_SPEED, 0);
    return r < 0 ? -errno : r;
}

/** Gives the interface back to the kernel's own driver (Android's audio sees the DAC again). */
JNIEXPORT jint JNICALL FN(reattach)(JNIEnv *env, jobject thiz, jint fd, jint ifc) {
    struct usbdevfs_ioctl cmd = { .ifno = ifc, .ioctl_code = USBDEVFS_CONNECT, .data = NULL };
    return ioctl(fd, USBDEVFS_IOCTL, &cmd) < 0 ? -errno : 0;
}

/** A port reset: the DAC is seen again as if replugged, so Android's audio takes it up afresh. */
JNIEXPORT jint JNICALL FN(reset)(JNIEnv *env, jobject thiz, jint fd) {
    return ioctl(fd, USBDEVFS_RESET, 0) < 0 ? -errno : 0;
}

JNIEXPORT jlong JNICALL FN(start)(JNIEnv *env, jobject thiz, jint fd, jint ep, jint maxPacket, jint packets, jint frameBytes,
                                  jlong nominal, jint fbEp, jint fbPacket, jboolean highSpeed, jint mfPerPacket, jint ringBytes) {
    Stream *s = calloc(1, sizeof(Stream));
    if (!s) return 0;
    s->fd = fd; s->ep = ep; s->maxPacket = maxPacket; s->packets = packets; s->frameBytes = frameBytes;
    s->nominal = (uint32_t)nominal; s->fbEp = fbEp; s->fbPacket = fbPacket; s->highSpeed = highSpeed; s->mfPerPacket = mfPerPacket;
    s->ringSize = (size_t)ringBytes;
    s->ring = calloc(1, s->ringSize);
    for (int k = 0; k < NURB; k++) { s->urb[k] = newUrb(packets); s->buf[k] = calloc(1, (size_t)packets * (size_t)maxPacket); }
    s->fbUrb = newUrb(1);
    atomic_store(&s->running, 1);
    if (pthread_create(&s->thread, NULL, run, s) != 0) {
        for (int k = 0; k < NURB; k++) { free(s->urb[k]); free(s->buf[k]); }
        free(s->fbUrb); free(s->ring); free(s);
        return 0;
    }
    return (jlong)(intptr_t)s;
}

JNIEXPORT jint JNICALL FN(write)(JNIEnv *env, jobject thiz, jlong h, jobject buffer, jint pos, jint len) {
    Stream *s = (Stream *)(intptr_t)h;
    uint8_t *src = (*env)->GetDirectBufferAddress(env, buffer);
    if (!s || !src) return -1;
    uint64_t head = atomic_load(&s->head), tail = atomic_load(&s->tail);
    size_t free_ = s->ringSize - (size_t)(head - tail);
    size_t n = (size_t)len < free_ ? (size_t)len : free_;
    n -= n % (size_t)s->frameBytes;
    size_t done = 0;
    while (done < n) {
        size_t at = (size_t)((head + done) % s->ringSize);
        size_t run = s->ringSize - at;
        if (run > n - done) run = n - done;
        memcpy(s->ring + at, src + pos + done, run);
        done += run;
    }
    atomic_store(&s->head, head + n);
    return (jint)n;
}

JNIEXPORT void JNICALL FN(setPlaying)(JNIEnv *env, jobject thiz, jlong h, jboolean on) {
    Stream *s = (Stream *)(intptr_t)h;
    if (s) atomic_store(&s->playing, on ? 1 : 0);
}

JNIEXPORT jlong JNICALL FN(frames)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? atomic_load(&s->frames) : 0;
}

JNIEXPORT jint JNICALL FN(flush)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    if (!s) return 0;
    int gen = atomic_load(&s->flushDone);
    atomic_store(&s->flushTo, atomic_load(&s->head));
    atomic_store(&s->flushAsked, 1);
    return gen + 1;
}

JNIEXPORT jint JNICALL FN(flushes)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? atomic_load(&s->flushDone) : 0;
}

JNIEXPORT jint JNICALL FN(queued)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? (jint)(atomic_load(&s->head) - atomic_load(&s->tail)) : 0;
}

JNIEXPORT jint JNICALL FN(error)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? atomic_load(&s->error) : 0;
}

JNIEXPORT jlong JNICALL FN(underruns)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? atomic_load(&s->underruns) : 0;
}

JNIEXPORT jlong JNICALL FN(feedback)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    return s ? (jlong)atomic_load(&s->fb) : 0;
}

JNIEXPORT void JNICALL FN(stop)(JNIEnv *env, jobject thiz, jlong h) {
    Stream *s = (Stream *)(intptr_t)h;
    if (!s) return;
    atomic_store(&s->running, 0);
    pthread_join(s->thread, NULL);
    for (int k = 0; k < NURB; k++) { free(s->urb[k]); free(s->buf[k]); }
    free(s->fbUrb);
    free(s->ring);
    free(s);
}
