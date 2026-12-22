@echo off
rem Runs one report. Control-M passes every value as --NAME=value, for example:
rem   run-report.bat --REPORT_ID=MY_REPORT --REPORT_YEAR=2025 --REPORT_QUARTER=4
rem
rem Environment variable for a server that runs only one environment:
rem   REPORT_ENV        this server's environment: dev, uat or prod (settings: config\application-<environment>.yaml)
rem                     On a server that runs several, leave it out and pass --REPORT_ENV=uat in each job.
rem Optional ones:
rem   REPORT_HOME       folder holding config\ and logs\   (default: this file's folder)
rem                     A job can pass --REPORT_HOME=D:\report instead, which wins.
rem   REPORT_LOGS       folder for the log files           (default: logs\ in REPORT_HOME)
rem                     A job can pass --REPORT_LOGS=E:\report-logs instead, which wins.
rem   REPORT_JAR        the application                    (default: report-engine.jar next to this file)
rem   REPORT_JAVA_OPTS  Java settings                      (default: -Xmx512m)
setlocal DisableDelayedExpansion
if not defined REPORT_HOME set "REPORT_HOME=%~dp0."
if not defined REPORT_JAR set "REPORT_JAR=%~dp0report-engine.jar"
if not defined REPORT_JAVA_OPTS set "REPORT_JAVA_OPTS=-Xmx512m"
set "REPORT_JAVA=java"
if defined JAVA_HOME set "REPORT_JAVA=%JAVA_HOME%\bin\java"

"%REPORT_JAVA%" %REPORT_JAVA_OPTS% "-Dreport.home=%REPORT_HOME%" -jar "%REPORT_JAR%" %*
set "RC=%ERRORLEVEL%"
endlocal & exit /b %RC%
