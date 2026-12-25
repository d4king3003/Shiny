@echo off
rem Abre Shiny para PC desde el codigo (etapa 1). Usa el Java que trae Android Studio.
rem La primera vez tarda mas: compila el modulo de escritorio.
if not defined JAVA_HOME set "JAVA_HOME=C:\Program Files\Android\Android Studio\jbr"
cd /d "%~dp0"
call gradlew.bat :desktop:run --console=plain -q
if errorlevel 1 pause
