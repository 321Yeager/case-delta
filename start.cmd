@echo off
setlocal
cd /d "%~dp0"
java -Dfile.encoding=UTF-8 Launch.java
if errorlevel 1 pause
endlocal
