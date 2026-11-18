@echo off
rem Builds ocgcore.dll (edo9300/ygopro-core, AGPL-3.0) for Windows x64 with the Visual Studio C++ compiler.
rem Same settings as the core's premake5.lua: Lua compiled as C++, static runtime, functions exported.
setlocal enabledelayedexpansion
set VSWHERE=%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe
for /f "usebackq tokens=*" %%i in (`"%VSWHERE%" -latest -property installationPath`) do set VS=%%i
call "%VS%\VC\Auxiliary\Build\vcvars64.bat" >nul || exit /b 1

set SRC=%~dp0ygopro-core
set OUT=%~dp0out\windows-x64
if exist "%OUT%" rmdir /s /q "%OUT%"
mkdir "%OUT%\obj"
cd /d "%SRC%"

set LUAFILES=
for %%f in (lua\src\*.c) do (
  set skip=
  for %%x in (lbitlib lcorolib ldblib linit loadlib loslib ltests lua luac lutf8lib onelua) do if /i "%%~nf"=="%%x" set skip=1
  if not defined skip set LUAFILES=!LUAFILES! %%f
)

cl /nologo /c /O2 /MT /GR- /EHsc /TP /DNDEBUG /Ilua /FIluaconf-customize.h %LUAFILES% /Fo"%OUT%\obj\\" || exit /b 1
cl /nologo /c /O2 /MT /GR- /EHsc /std:c++17 /DNDEBUG /DWIN32 /D_WIN32 /DNOMINMAX /DOCGCORE_EXPORT_FUNCTIONS /Ilua\src *.cpp /Fo"%OUT%\obj\\" || exit /b 1
link /nologo /DLL /OUT:"%OUT%\ocgcore.dll" "%OUT%\obj\*.obj" || exit /b 1
del "%OUT%\ocgcore.exp" "%OUT%\ocgcore.lib" 2>nul
rmdir /s /q "%OUT%\obj"
echo built %OUT%\ocgcore.dll
