@echo off
setlocal
cd /d "%~dp0"
if not defined ZK set "ZK=C:\temp\apache-zookeeper-3.9.7-bin"
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
if not exist "%ZK%\lib\zookeeper-3.9.7.jar" (
  echo Confira ZK e a instalacao do ZooKeeper 3.9.7.
  exit /b 1
)
set "CP=build;%ZK%\lib\*"
if /i "%~1"=="compilar" (
  if not exist build mkdir build
  javac -encoding UTF-8 -cp "%CP%" -d build src\Coordenacao.java src\Folha.java
  exit /b
)
java -Dlogback.configurationFile=logback.xml -cp "%CP%" Folha %*
exit /b %errorlevel%
