@echo off
rem Avvia MyWhoosh2Garmin senza finestra di console. Prima esegui: mvn package
start "" javaw -jar "%~dp0target\mywhoosh2garmin.jar"
