@echo off
cd /d "%~dp0"
echo Installing PyInstaller...
python -m pip install --upgrade pyinstaller
echo Building DMini.exe...
python -m PyInstaller --noconfirm --clean --onefile --windowed --name DMini --icon assets\icon.ico --add-data "assets;assets" main.py
echo.
echo Done! Output: dist\DMini.exe
pause
