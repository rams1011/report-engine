# Report Engine

One command-line application for every report. A report is a YAML definition, a SQL file and an Excel template; no code.

```bat
run-report.bat --REPORT_ID=SALES_QTR --REPORT_YEAR=2025 --REPORT_QUARTER=4
```

**Status: milestone 3.** Reports from end to end: all kinds of parameters, one or more SQL queries on one or more databases, Excel template, a folder for each report in each environment, and a check of the whole configuration. Delivery to several places, SFTP, CSV, encrypted passwords and audit events follow in later milestones.

## Build

Needs Java 17 or later, Maven, and `excel-template-engine` installed locally (`mvn install` in that project).

```shell
mvn package
```

## Environments

Report definitions use names such as `SALES_DB` and `FINANCE_REPORTS`. Each environment says what they stand for, so a definition is the same everywhere.

| File in `config` | Holds |
|---|---|
| `application.yaml` | what is the same everywhere |
| `application-local.yaml` | a developer's PC, with the H2 test database |
| `application-dev.yaml`, `-uat.yaml`, `-prod.yaml` | each environment's databases, folders and values |

```yaml
# config\application-uat.yaml
report:
  datasources:
    SALES_DB:
      url: "jdbc:sqlserver://server;databaseName=sales;integratedSecurity=true"
  destinations:                 # complete paths, also //server/share/folder
    FINANCE_REPORTS: { folder: "D:/reports/uat/finance" }
  parameters:                   # values of "environment" parameters
    REGION_CODE: "007"          # in quotes, or YAML turns it into the number 7
```

**`REPORT_ENV`** chooses the file: `uat` reads `application-uat.yaml`. Where it is set depends on the server:

| Server | Set `REPORT_ENV` |
|---|---|
| runs one environment, such as production | as an environment variable on the server. A job that asks for another environment is refused |
| runs several, such as dev and UAT | not on the server; every job passes `--REPORT_ENV=uat` |

Without an environment, or without its file, nothing runs (exit code 3). Keep only the files a server may use in its `config` folder: without `application-prod.yaml`, no job there can reach production.

To give the environments of one server their own report definitions, so that a change can be tested in dev before UAT, set this in `application.yaml`: `definitions-folder: ${report.home}/definitions/${report.env}`.

## Install on a server

```
report-engine\
├── run-report.bat
├── report-engine.jar
├── config\
│   ├── application.yaml
│   └── application-uat.yaml    only the environments this server may run
├── definitions\                reports, sql, templates; or a folder per vertical with those three
└── logs\                       created by the engine: one JSON file per run, for Elastic
```

If the server runs only one environment, set `REPORT_ENV` as a system variable, for example `setx REPORT_ENV uat /M` as administrator, and restart the Control-M agent so that it sees the variable.

- `${report.home}` in the settings stands for the folder that contains `config` and `logs`.
- Passwords are not supported yet, and one in the address is refused.
- Integrated security needs the SQL Server driver's `mssql-jdbc_auth` DLL on the server's path, and a service account that may read the database.
- Give the account read access only. The engine checks that a query is a single `SELECT`, but that only catches mistakes.

## Add a report

```
definitions\
├── reports\SALES_QTR.yaml      named after the report ID
├── sql\sales.sql
└── templates\sales.xlsx
```

A vertical can have its own folder with the same three folders, so that its team owns its reports, for example through `CODEOWNERS` in Git. Both layouts can be used together:

```
definitions\
├── reports\ sql\ templates\      shared
├── finance\
│   ├── reports\ALL7_YTD.yaml
│   ├── sql\all7.sql
│   └── templates\all7.xlsx
└── claims\
    └── reports\ sql\ templates\
```

- In a vertical's report, `sql/all7.sql` means the vertical's own `finance\sql\all7.sql`. It can't use the files of another vertical or of the shared folders.
- A report ID must be unique across all folders, because Control-M passes only the ID. If an ID is used twice, both reports stop with exit code 3, and the check lists it.
- A vertical is any folder below `definitions` that has a `reports` folder, one level deep. Nothing needs to be configured.

```yaml
# yaml-language-server: $schema=../../schema/report-definition.schema.json
formatVersion: 1
reportId: SALES_QTR
owner: finance
datasource: SALES_DB
queryTimeoutSeconds: 300                   # optional, 300 if left out

parameters:                                # resolved from top to bottom
  - { name: REPORT_YEAR,    type: Integer,       source: input, required: true, min: 2000, max: 2100 }
  - { name: REPORT_QUARTER, type: Integer,       source: input, required: true, min: 1, max: 4 }
  - { name: REGION,         type: String,        source: fixed, value: EAST }
  - { name: RUN_TIMESTAMP,  type: LocalDateTime, source: system }
  - { name: PERIOD_START,   type: LocalDate,     source: derived, expression: "quarterStart(REPORT_YEAR, REPORT_QUARTER)" }
  - { name: PERIOD_END,     type: LocalDate,     source: derived, expression: "quarterEnd(REPORT_YEAR, REPORT_QUARTER)" }

datasets:
  sales: { query: sql/sales.sql }          # {{sales.AMOUNT}} in the template

output:
  template: templates/sales.xlsx
  fileName: "sales_{REPORT_YEAR}Q{REPORT_QUARTER}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx"
  textFormats: { date: MM/dd/yyyy }        # optional: dates inside text

destination: { target: FINANCE_REPORTS }   # names a folder in the environment's settings
```

| | |
|---|---|
| **Types** | `String`, `Integer`, `Long`, `BigDecimal`, `Boolean`, `LocalDate`, `LocalDateTime` |
| **Functions** | `yearStart(year)`, `yearEnd(year)`, `quarterStart(year, quarter)`, `quarterEnd(year, quarter)`, `monthStart(year, month)`, `monthEnd(year, month)`, `format(date, 'pattern')`, `join(list, 'separator')` |
| **In SQL** | `:REPORT_YEAR`. Values are always bound, never put into the text |
| **In the template** | `{{REPORT_YEAR}}` and `{{sales.AMOUNT}}`. See the README of `excel-template-engine` |
| **In the file name** | `{REPORT_YEAR}`, `{REPORT_MONTH:00}` for leading zeros, `{RUN_TIMESTAMP:yyyyMMdd}` for dates |
| **Built in** | `REPORT_ID`, the definition's `reportId`, can be used everywhere without declaring it: `{{REPORT_ID}}`, `:REPORT_ID`, `{REPORT_ID}` |

Every column of a dataset's query needs its own name; use `AS`.

### Help while you write

The first line of a definition connects it to [its schema](schema/report-definition.schema.json). IntelliJ, and VS Code with its YAML extension, then:

- **suggest** keys and values (Ctrl+Space)
- **explain** a key (Ctrl+Q in IntelliJ)
- **mark mistakes**, such as a misspelt key, a missing `value`, or `min` on a text

The path is relative to the file: `../../schema/…` from `definitions/reports`, `../../../schema/…` from a vertical's `definitions/finance/reports` or from `demo/definitions/reports`. Every new definition needs this line; the engine itself ignores it.

The schema sees only one file. For SQL files, templates, parameter names, databases and folders, run **Check all reports**, a run configuration that comes with the project (it needs the Maven profile `demo`).

When the format changes, change the schema too. `ReportDefinitionSchemaTest` fails if a key or choice is missing.

### Where a parameter's value comes from

| `source` | Value | Its own keys |
|---|---|---|
| `input` | Control-M | `required`, `default` |
| `fixed` | the definition | `value`; `overridable: true` lets Control-M pass another one |
| `environment` | `report.parameters` in the environment's settings | |
| `lookup` | a query that gives one row with one column | `query`; `datasource` if it isn't the report's |
| `derived` | calculated from parameters above it | `expression` |
| `system` | the engine: `RUN_TIMESTAMP` | |

A lookup may use the parameters above it, and runs only when all inputs are correct:

```yaml
- { name: LAST_CLOSED, type: LocalDate, source: lookup, query: sql/last-closed.sql }
```

### Rules for values

| Key | For |
|---|---|
| `min`, `max` | numbers |
| `allowed: [MA, NH]` | the only values accepted |
| `pattern: "[A-Z]{2}"` | text; a regular expression for the whole value |
| `multiple: true` | several values, for `input`, `fixed` and `environment` |

`sensitive: true` hides a parameter's value in the log and in the engine's messages, for example for a tax number. Such a parameter can't be part of a file name, and a parameter derived from it must be sensitive too. A database's own error message can still contain a value, and so can text written directly in the SQL.

Several values are passed as `--STATES=MA,NH` and used as `WHERE state IN (:STATES)`. Every value must follow the rules. A value can't contain a comma, and at most 2,000 are possible. An `input` with several values must be `required` or have a `default`. To show them in a file name or template, use `join(STATES, '-')`.

### Several queries in one report

Datasets run in the order listed. Each keeps its own columns and order.

```yaml
datasource: SALES_DB
snapshot: true                                            # optional

datasets:
  totals: { query: sql/totals.sql, shape: row }           # {{totals.AMOUNT}} anywhere
  sales:  { query: sql/sales.sql }                        # {{#each sales}} … {{/each}}
  fees:   { query: sql/fees.sql, datasource: FEES_DB }    # from another database
```

- **`shape: row`** is for single values such as a total. The query must give exactly one row, or the run fails.
- **`snapshot: true`** lets all queries on one data source, lookups included, see the data as it was when the first one started. A total then matches its details even if the data changes during the run. Two data sources have separate snapshots.
  - On SQL Server, a DBA must allow it once per database: `ALTER DATABASE … SET ALLOW_SNAPSHOT_ISOLATION ON`. Without that, the run fails with SQL Server's message. The configuration check doesn't find this.

### Limits and missing data

| Key under `output` | Meaning |
|---|---|
| `maxRows` | The most rows all datasets may have together, 20,000 if left out. `shape: row` doesn't count. With more, the run fails; a report is never cut short. For a higher limit, give Java more memory with `REPORT_JAVA_OPTS` |
| `whenEmpty` | If no dataset has rows: `PRODUCE` writes the file anyway (default), `SKIP` succeeds without a file, `FAIL` gives exit code 2. `shape: row` counts only if the report has nothing else |

If only one dataset is empty, the file is always written. The template can show a message with `{{#unless fees}}`.

### Where the file goes

```yaml
destination: { target: FINANCE_REPORTS, path: "sales/{REPORT_YEAR}" }
```

`target` is required and names a folder in the environment's settings. `path` is optional: folders below it, with parameters as in a file name. Missing folders are created. A path can't leave its destination, so `..` is refused.

## Check before you deploy

```bat
run-report.bat --CHECK_CONFIG=true
run-report.bat --CHECK_CONFIG=true --REPORT_ID=SALES_QTR
```

Checks every report, or only one, in this environment without producing anything. The exit code is `0`, or `3` if anything is wrong.

- **Checked:** definitions, their SQL files and templates, this environment's values, the connection to each database, and write access to each destination.
- **Not checked:** queries aren't run, so a wrong table or column is only found by a run. So is a wrong name inside a repeated row of a template.

## Exit codes

| Code | Meaning |
|---|---|
| `0` | The report was produced |
| `1` | Temporary failure, such as no connection to the database: run it again |
| `2` | The report could not be produced, for example because of an SQL error or a name in the template without data |
| `3` | Wrong parameters, definition or settings: running it again won't help |

## Logs

Both the console and the JSON file in `logs` show each run's:

- account, computer and environment
- inputs from Control-M, then every parameter with its value and source
- queries: SQL file, database, values and SQL text, logged before the query runs, so a failed one is there too
- row counts, columns and times
- template, destination and file

Only the JSON file has stack traces. Report data is not logged. The file has one JSON object per line in Elastic's format, and every line carries:

| Field | Identifies |
|---|---|
| `service.environment` | the environment |
| `report.id` | the report |
| `trace.id` | this run; also shown on the console |
| `span.id`, `report.step` | the step, such as `query sales` |
| `controlm.order_id` | the Control-M order, if passed as `--CONTROLM_ORDER_ID=…` |

## Run on your PC

Environment `local` uses the H2 database and the sample reports in `demo`, which is not in Git.

```bat
mvn -Pdemo package
demo\run-demo.bat --REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=10
```

In IntelliJ, tick the Maven profile `demo`, reload Maven, and run `com.tx.report.ReportEngineApplication` with the working directory set to this project, the environment variable `REPORT_ENV=local`, and the report's `--NAME=value` arguments.

## Extend

| Interface | Today | Chosen by |
|---|---|---|
| `ReportDefinitionStore` | YAML files | `report.definition-store`, default `yaml` |
| `ResourceStore` (SQL and templates) | files | `report.resource-store`, default `files` |
| `DataSourceProvider` | server settings | |
| `ReportWriter` | Excel template | `output.type` in the definition |

`DatabaseStores` in the tests shows both stores working from database tables.
