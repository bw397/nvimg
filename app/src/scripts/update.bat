
@rem Run the version that nvimg has installed, if any. (Added from update.bat; see Updates.java.)
set UPDATES=%LOCALAPPDATA%\nvimg\app
if not defined LOCALAPPDATA set UPDATES=%USERPROFILE%\AppData\Local\nvimg\app
set UPDATE=
if not exist "%UPDATES%\current" goto noUpdate
for /f "usebackq tokens=1,2" %%a in ("%UPDATES%\current") do if "%%b"=="__VERSION__" set UPDATE=%%a
if not defined UPDATE goto noUpdate
if "%UPDATE%"=="__VERSION__" goto noUpdate
if not exist "%UPDATES%\v%UPDATE%\bin\nvimg.bat" goto noUpdate
endlocal & "%UPDATES%\v%UPDATE%\bin\nvimg.bat" %*

:noUpdate
