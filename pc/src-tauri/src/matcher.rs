//! Whether two songs are the very same recording, so that your own lossless file may play in place of
//! the YouTube Music song (as the phone's TrackMatcher, after PODIUM's EXACT tier, GPL-3.0). Strict on
//! purpose: a near miss is no copy.
//!
//! - The titles, normalised, name the same song (packaging like "Official Audio" set aside), and their
//!   version words agree both ways: "Song (Live)" is never "Song", a remix never the original.
//! - The song's main artist is among the file's artists.
//! - Both lengths are known and within [TOLERANCE_MS] (±3 s).
//! - A remaster said on one side only is taken only from the same album.

use crate::yt::Song;
use unicode_normalization::UnicodeNormalization;

pub const TOLERANCE_MS: u64 = 3_000;

/// Words in brackets or after a dash that only package a song, never make it another.
const PACKAGING: &[&str] = &[
    "official audio", "official video", "official music video", "official lyric video", "lyric video", "lyrics video",
    "lyrics", "lyric", "audio", "video", "visualizer", "visualiser", "hd", "hq", "4k", "explicit", "clean", "color coded",
];

/// Words that make another version of the song: they must be on both sides, or on neither.
const VERSIONS: &[&str] = &[
    "live", "en vivo", "ao vivo", "en directo", "remix", "mix", "acoustic", "acustico", "unplugged", "instrumental",
    "karaoke", "demo", "edit", "radio edit", "extended", "sped up", "slowed", "reverb", "cover", "version", "versión",
    "remake", "rework", "bootleg", "mashup", "orchestral", "piano", "a cappella", "acapella", "8d",
];

#[derive(Debug, PartialEq)]
struct Title {
    base: String,
    versions: Vec<String>,
    remaster: bool,
    featured: Vec<String>,
}

/// Lower case, accents off, only letters, digits and single spaces.
fn fold(s: &str) -> String {
    let s: String = s.to_lowercase().nfd().filter(|c| !unicode_normalization::char::is_combining_mark(*c)).collect();
    let s: String = s.chars().map(|c| if c.is_alphanumeric() { c } else { ' ' }).collect();
    s.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// The song's name apart from what's said around it: its version words, a remaster, featured artists.
fn analyse(title: &str) -> Title {
    let mut base = String::new();
    let mut notes: Vec<String> = Vec::new();
    let mut depth = 0;
    let mut note = String::new();
    for c in title.chars() {
        match c {
            '(' | '[' | '{' => {
                depth += 1;
                if depth == 1 {
                    note.clear();
                    continue;
                }
            }
            ')' | ']' | '}' if depth > 0 => {
                depth -= 1;
                if depth == 0 {
                    notes.push(note.clone());
                    continue;
                }
            }
            _ => {}
        }
        if depth > 0 { note.push(c) } else { base.push(c) }
    }
    // "Song - Live at Wembley", "Song - 2011 Remaster": what follows a spaced dash is a note too.
    if let Some(at) = base.find(" - ") {
        notes.push(base[at + 3..].to_string());
        base.truncate(at);
    }
    let mut featured = Vec::new();
    let mut base_f = fold(&base);
    let padded = format!(" {base_f} ");
    for word in [" feat ", " ft ", " featuring ", " with "] {
        if let Some(at) = padded.find(word) {
            featured.extend(split_artists(&padded[at + word.len()..]));
            base_f = padded[..at].trim().to_string();
            break;
        }
    }
    let mut versions = Vec::new();
    let mut remaster = false;
    for n in notes {
        let f = fold(&n);
        if f.is_empty() || PACKAGING.contains(&f.as_str()) {
            continue;
        }
        for word in ["feat ", "ft ", "featuring ", "with "] {
            if let Some(rest) = f.strip_prefix(word) {
                featured.extend(split_artists(rest));
            }
        }
        if f.starts_with("feat ") || f.starts_with("ft ") || f.starts_with("featuring ") || f.starts_with("with ") {
            continue;
        }
        if f.contains("remaster") {
            remaster = true;
            continue;
        }
        for v in VERSIONS {
            let v = fold(v);
            if f.split(' ').collect::<Vec<_>>().windows(v.split(' ').count()).any(|w| w.join(" ") == v) && !versions.contains(&v) {
                versions.push(v);
            }
        }
        // A note that says something else (a film's name, a year) still makes it another song when it isn't packaging.
        if versions.is_empty() && !f.chars().all(|c| c.is_ascii_digit() || c == ' ') {
            versions.push(f);
        }
    }
    versions.sort();
    Title { base: base_f, versions, remaster, featured }
}

/// The names in an artist line: "A, B & C feat. D" is A, B, C and D.
fn split_artists(line: &str) -> Vec<String> {
    let f = format!(" {} ", fold(line));
    let mut parts = vec![f];
    for sep in [" feat ", " ft ", " featuring ", " and ", " y ", " x ", " with ", " con ", " vs "] {
        parts = parts.iter().flat_map(|p| p.split(sep).map(|s| format!(" {} ", s.trim())).collect::<Vec<_>>()).collect();
    }
    let mut out: Vec<String> = Vec::new();
    for p in parts {
        // fold() turned "," and "&" into spaces: the line as written is split by them before folding.
        let p = p.trim().to_string();
        if !p.is_empty() && !out.contains(&p) {
            out.push(p);
        }
    }
    out
}

fn artists(line: &str) -> Vec<String> {
    let mut out = Vec::new();
    for piece in line.split([',', '&', '/', ';', '·']) {
        for name in split_artists(piece) {
            if !out.contains(&name) {
                out.push(name);
            }
        }
    }
    out
}

fn same_album(a: &Option<String>, b: &Option<String>) -> bool {
    match (a, b) {
        (Some(a), Some(b)) => {
            let (a, b) = (analyse(a).base, analyse(b).base);
            !a.is_empty() && a == b
        }
        _ => false,
    }
}

/// Whether [have] is the very recording [want] is.
pub fn matches(want: &Song, have: &Song) -> bool {
    let (Some(da), Some(db)) = (want.duration_ms, have.duration_ms) else { return false };
    da.abs_diff(db) <= TOLERANCE_MS && same_recording(want, have)
}

/// The same title, version and artists, length aside.
fn same_recording(want: &Song, have: &Song) -> bool {
    let (a, b) = (analyse(&want.title), analyse(&have.title));
    if a.base.is_empty() || a.base != b.base || a.versions != b.versions {
        return false;
    }
    let want_names = artists(&want.artists);
    let mut have_names = artists(&have.artists);
    // The album's artist counts too, for a file that credits only its guest.
    if let Some(aa) = &have.album_artist {
        have_names.extend(artists(aa));
    }
    have_names.extend(b.featured.iter().cloned());
    let Some(primary) = want_names.first() else { return false };
    if !have_names.contains(primary) {
        return false;
    }
    // Featured artists named on either side are the other's.
    let mut want_all = want_names.clone();
    want_all.extend(a.featured.iter().cloned());
    if b.featured.iter().any(|f| !want_all.contains(f)) || a.featured.iter().any(|f| !have_names.contains(f)) {
        return false;
    }
    if a.remaster != b.remaster && !same_album(&want.album, &have.album) {
        return false;
    }
    true
}

/// Your own lossless file that is [song]'s very recording, the same album first, then Hi-Res first;
/// with [hi_res] false, only CD-quality files (16 bits, 48 kHz at most).
pub fn best_copy<'a>(song: &Song, files: &'a [Song], hi_res: bool) -> Option<&'a Song> {
    if song.id.starts_with("file:") {
        return None;
    }
    let fits = |f: &Song| match f.quality.as_deref() {
        Some("Hi-Res") => hi_res,
        Some(_) => true,
        None => false,
    };
    let mut found: Vec<&Song> = if song.duration_ms.is_some() {
        files.iter().filter(|f| fits(f) && matches(song, f)).collect()
    } else {
        // Some rows (an artist's top songs, a search card) give no length: then the same title, version
        // and artists, and either the same album or the only such file you have.
        let named: Vec<&Song> = files.iter().filter(|f| fits(f) && same_recording(song, f)).collect();
        let album: Vec<&Song> = named.iter().copied().filter(|f| same_album(&song.album, &f.album)).collect();
        if !album.is_empty() { album } else if named.len() == 1 { named } else { Vec::new() }
    };
    found.sort_by_key(|f| (!same_album(&song.album, &f.album), f.quality.as_deref() != Some("Hi-Res")));
    found.into_iter().next()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(title: &str, artists: &str, ms: u64) -> Song {
        Song { id: "yt".into(), title: title.into(), artists: artists.into(), album: Some("Starboy".into()), duration_ms: Some(ms), art: None, artist_id: None, album_id: None, explicit: false, quality: None, album_artist: None }
    }
    fn file(title: &str, artists: &str, ms: u64) -> Song {
        Song { id: "file:x".into(), quality: Some("Lossless".into()), ..song(title, artists, ms) }
    }

    #[test]
    fn the_same_song_is_a_copy() {
        assert!(matches(&song("Starboy", "The Weeknd, Daft Punk", 230_000), &file("Starboy", "The Weeknd", 231_500)));
        assert!(matches(&song("Starboy (Official Audio)", "The Weeknd", 230_000), &file("Starboy", "The Weeknd", 230_000)));
    }

    #[test]
    fn another_version_is_not() {
        assert!(!matches(&song("Starboy", "The Weeknd", 230_000), &file("Starboy (Live)", "The Weeknd", 230_000)));
        assert!(!matches(&song("Starboy (Live)", "The Weeknd", 230_000), &file("Starboy", "The Weeknd", 230_000)));
        assert!(!matches(&song("Starboy", "The Weeknd", 230_000), &file("Starboy - Kygo Remix", "The Weeknd", 230_000)));
    }

    #[test]
    fn length_and_artist_must_agree() {
        assert!(!matches(&song("Starboy", "The Weeknd", 230_000), &file("Starboy", "The Weeknd", 234_000)));
        assert!(!matches(&song("Starboy", "The Weeknd", 230_000), &file("Starboy", "Someone Else", 230_000)));
        assert!(!matches(&song("Starboy", "Daft Punk, The Weeknd", 230_000), &file("Starboy", "The Weeknd", 230_000)));
    }

    #[test]
    fn a_remaster_needs_the_same_album() {
        assert!(matches(&song("Starboy", "The Weeknd", 230_000), &file("Starboy (2016 Remaster)", "The Weeknd", 230_000)));
        let mut other = file("Starboy (2016 Remaster)", "The Weeknd", 230_000);
        other.album = Some("Greatest Hits".into());
        assert!(!matches(&song("Starboy", "The Weeknd", 230_000), &other));
    }

    #[test]
    fn no_length_needs_the_album_or_one_file() {
        let mut want = song("Starboy", "The Weeknd", 0);
        want.duration_ms = None;
        let files = vec![file("Starboy", "The Weeknd", 230_000)];
        assert_eq!(best_copy(&want, &files, true).map(|s| s.id.as_str()), Some("file:x"));
        want.album = None;
        assert!(best_copy(&want, &files, true).is_some());
        let mut other = file("Starboy", "The Weeknd", 230_000);
        other.album = Some("Greatest Hits".into());
        other.id = "file:y".into();
        let two = vec![file("Starboy", "The Weeknd", 230_000), other];
        assert!(best_copy(&want, &two, true).is_none());
        let live = vec![file("Starboy (Live)", "The Weeknd", 230_000)];
        assert!(best_copy(&want, &live, true).is_none());
    }

    #[test]
    fn the_album_artist_counts() {
        let mut f = file("DÁKITI", "JHAYCO", 205_090);
        assert!(!matches(&song("DÁKITI", "Bad Bunny, JHAYCO", 205_000), &f));
        f.album_artist = Some("Bad Bunny".into());
        assert!(matches(&song("DÁKITI", "Bad Bunny, JHAYCO", 205_000), &f));
    }

    #[test]
    fn hi_res_first() {
        let mut hi = file("Starboy", "The Weeknd", 230_000);
        hi.quality = Some("Hi-Res".into());
        hi.id = "file:hi".into();
        let cd = file("Starboy", "The Weeknd", 230_000);
        let files = vec![cd, hi];
        assert_eq!(best_copy(&song("Starboy", "The Weeknd", 230_000), &files, true).map(|s| s.id.as_str()), Some("file:hi"));
        assert_eq!(best_copy(&song("Starboy", "The Weeknd", 230_000), &files, false).map(|s| s.id.as_str()), Some("file:x"));
    }
}
