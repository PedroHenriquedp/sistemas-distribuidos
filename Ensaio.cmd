@echo off
if not defined JAVA_HOME if exist "%APPDATA%\.minecraft\runtime\java-runtime-delta\windows\java-runtime-delta\bin\javac.exe" set "JAVA_HOME=%APPDATA%\.minecraft\runtime\java-runtime-delta\windows\java-runtime-delta"
if not defined JAVA_HOME (
  echo Defina JAVA_HOME apontando para o JDK 21 antes de iniciar o ensaio.
  pause
  exit /b 1
)
set "PATH=%JAVA_HOME%\bin;%PATH%"
set "ZK=C:\temp\apache-zookeeper-3.9.7-bin"
set "ZK_SERVIDOR=127.0.0.1:2181"
cd /d "%~dp0" || exit /b 1
if not "%~1"=="" goto %1
call folha.bat compilar
if errorlevel 1 (
  pause
  exit /b 1
)
wt.exe -w new new-tab -d "%~dp0." --title ZooKeeper --suppressApplicationTitle cmd /k Ensaio.cmd servidor ; ^
  new-tab -d "%~dp0." --title Lider --suppressApplicationTitle cmd /k Ensaio.cmd lider ; ^
  new-tab -d "%~dp0." --title Sucessor --suppressApplicationTitle cmd /k Ensaio.cmd lider ; ^
  new-tab -d "%~dp0." --title Lento --suppressApplicationTitle cmd /k Ensaio.cmd lento ; ^
  new-tab -d "%~dp0." --title Worker-A --suppressApplicationTitle cmd /k Ensaio.cmd worker ; ^
  new-tab -d "%~dp0." --title Worker-B --suppressApplicationTitle cmd /k Ensaio.cmd worker ; ^
  new-tab -d "%~dp0." --title Controle --suppressApplicationTitle cmd /k Ensaio.cmd controle
exit /b

:servidor
cd /d "%ZK%"
call bin\zkServer.cmd
exit /b

:lider
echo Depois de iniciar a competencia, execute primeiro em Lider e depois em Sucessor:
echo .\folha.bat lider 2026-01
echo Ao abrir AUDITORIA, interrompa apenas o lider original com Ctrl+C.
exit /b

:lento
echo Execute antes dos outros workers. Aguarde LOCK antes de iniciar A e B.
echo .\folha.bat worker 2026-01 120000
echo Quando a barreira chegar a 7/8, pressione Ctrl+C aqui.
exit /b

:worker
echo Depois que o worker lento mostrar LOCK, execute:
echo .\folha.bat worker 2026-01 3000
exit /b

:controle
echo Aguarde o ZooKeeper iniciar. Use o mesmo mes em todas as abas.
echo Para repetir, escolha outro mes livre e ajuste os comandos.
echo.
echo 1. .\folha.bat iniciar 2026-01
echo 2. Siga as instrucoes em Lider, Sucessor, Lento, Worker-A e Worker-B.
echo 3. Acompanhe com .\folha.bat estado 2026-01
echo 4. Depois de FECHADA, execute .\folha.bat exportar 2026-01
exit /b
