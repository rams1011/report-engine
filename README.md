# Report Engine: developer handbook

One command-line application produces every report. A report needs no Java code, just three kinds of file:

| File | Holds |
|---|---|
| `reports\QSALL7.yaml` | the **definition**: parameters, queries, output and destination |
| `sql\all7-dwp.sql`, `sql\all7-surcharge.sql` | the **queries**: one SQL `SELECT` each |
| `templates\quicksolver-all7-ytd.xlsx` | the **Excel template**: your layout, with `{{placeholders}}` where the data goes; or a **CSV template** for a CSV file ([Section 8.6](#86-csv-files)) |

These folders are the usual layout, not a rule: the files can be in any folders, and the definition names its SQL and template relative to itself ([Section 10](#10-folders-and-verticals)).

The examples in this handbook use one report throughout: **QSALL7**, the QuickSolver-All7 premium and surcharge year-to-date report of the `FinanceReports` vertical. Its premiums come from `POLICY_DB` and its surcharges from their own database, `SURCHARGE_DB`.

Control-M starts a report like this:

```bat
run-report.bat --REPORT_ID=QSALL7 --REPORT_YEAR=2026 --REPORT_MONTH=10
```

This handbook explains how to onboard a report, from an empty folder to a Control-M job. It starts with a step-by-step guide and a complete example, then describes every feature, and ends with recipes and troubleshooting.

**Status: milestone 3.** Not available yet: delivery to several places, SFTP, encrypted passwords and audit events. See [What isn't possible yet](#17-what-isnt-possible-yet).

## Contents

1. [How a run works](#1-how-a-run-works)
2. [Set up your PC](#2-set-up-your-pc)
3. [Onboard a report, step by step](#3-onboard-a-report-step-by-step)
4. [A complete example](#4-a-complete-example)
5. [The report definition](#5-the-report-definition)
6. [Parameters](#6-parameters)
7. [Queries](#7-queries), and [data from an API](#76-data-from-an-api)
8. [The Excel template](#8-the-excel-template), and [CSV files](#86-csv-files)
9. [File name and destination](#9-file-name-and-destination)
10. [Folders and verticals](#10-folders-and-verticals)
11. [Environments](#11-environments)
12. [Check your work](#12-check-your-work)
13. [Run a report](#13-run-a-report)
14. [Logs](#14-logs)
15. [Recipes](#15-recipes)
16. [Troubleshooting](#16-troubleshooting)
17. [What isn't possible yet](#17-what-isnt-possible-yet)
18. [For engine developers](#18-for-engine-developers)

---

## 1. How a run works

1. **Environment:** the engine reads `config\application.yaml` and the environment's own file, such as `application-uat.yaml`. These say which databases, APIs and folders the names in a definition stand for.
2. **Definition:** it reads the report's YAML file and checks it completely, including its SQL files and template. Any mistake stops the run here with exit code 3.
3. **Parameters:** it resolves the parameters from top to bottom: values from Control-M, fixed values, the environment's values, calculations, and lookups in a database. A wrong value stops the run with exit code 3 **before any data query runs**.
4. **Data:** it runs each dataset's query, or calls its API, in order and checks the number of rows.
5. **Excel:** it fills the template with the parameters and the rows.
6. **Destination:** it writes the file to the report's folder for this environment.

Each run writes one JSON log file, and ends with an exit code for Control-M:

| Code | Meaning | What to do |
|---|---|---|
| `0` | The report was produced, or skipped with `whenEmpty: SKIP` | nothing |
| `1` | Temporary failure, such as no connection to the database or the API | run it again |
| `2` | The report could not be produced, for example because of an SQL error or a template name without data | fix the report or the data |
| `3` | Wrong parameters, definition or settings | fix them; running again won't help |

---

## 2. Set up your PC

You need Java 17 or later, Maven, and IntelliJ IDEA (Community is enough).

1. Install the template engine (`com.tx.template:template-engine`, which fills Excel and CSV templates) once: `mvn install` in its project, `..\excel-template-engine`.
2. Build with the sample reports: `mvn -Pdemo package`. The `demo` profile adds the H2 database that replaces SQL Server on your PC.
3. In IntelliJ, open this project, tick the Maven profile **`demo`** in the Maven tool window, and reload Maven.

The environment `local` (`config\application-local.yaml`) uses H2 and the sample reports in the `demo` folder. `demo` isn't in Git: it holds the client's report layouts.

**Run a report in IntelliJ:** create an *Application* run configuration with:

| Field | Value |
|---|---|
| Main class | `com.tx.report.ReportEngineApplication` |
| Working directory | this project's folder |
| Environment variables | `REPORT_ENV=local;DEMO_API_PASSWORD=demo-api-only` (or the VM option `-Dreport.env=local`). The second is the made-up password of the demo API; the local settings need it |
| Program arguments | the report's values, such as `--REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=10` |

**Check every report in IntelliJ:** run **Check all reports**, a run configuration that comes with the project.

**From the command line:**

```bat
demo\run-demo.bat --REPORT_ID=QUICKSOLVER_ALL7_YTD --REPORT_YEAR=2026 --REPORT_MONTH=10
demo\run-demo.bat --REPORT_ID=QUICKSOLVER_PERIL13_CSV --REPORT_YEAR=2025 --REPORT_QUARTER=4
demo\run-demo.bat --CHECK_CONFIG=true
```

The files are written below `demo\output`, and the logs to `logs`. The demo's version of QSALL7 has the ID `QUICKSOLVER_ALL7_YTD`, and reads premiums and surcharges from the one H2 database.

**The API demo:** `QUICKSOLVER_DIA_API` reads the quarter's DIA assessments from a web API instead of a database ([Section 7.6](#76-data-from-an-api)). `demo\run-demo-api.bat` starts a made-up API on `http://localhost:8089` (`demo\api\DemoApi.java`, run by Java itself, with no build). It serves the policies of `demo\policy-data.sql` as JSON, with an HTTP Basic login. Start it in one window, and run the report in another:

```bat
demo\run-demo-api.bat
demo\run-demo.bat --REPORT_ID=QUICKSOLVER_DIA_API --REPORT_YEAR=2025 --REPORT_QUARTER=4
```

The password is `DEMO_API_PASSWORD`, which both scripts set to a made-up value unless it is set already. To see the failures, stop the API (exit code 1), or run with another password: `set DEMO_API_PASSWORD=wrong` (exit code 3).

**Help while you write YAML:** the first line of every definition connects it to the [schema](schema/report-definition.schema.json):

```yaml
# yaml-language-server: $schema=../../schema/report-definition.schema.json
```

IntelliJ then **suggests** keys and values (Ctrl+Space), **explains** a key (Ctrl+Q), and **marks mistakes** as you type, such as a misspelt key or `min` on a text. The path is relative to the file:

| Definition in | First line starts with |
|---|---|
| `definitions\reports` | `../../schema/...` |
| `definitions\FinanceReports\reports` (a vertical), `demo\definitions\reports` | `../../../schema/...` |

Each further folder level adds one `../`.

---

## 3. Onboard a report, step by step

| # | Step | Details |
|---|---|---|
| 1 | **Agree the report** with its owner: the layout, the parameters Control-M passes, the databases, and where the file goes | |
| 2 | **Choose a report ID**, such as `QSALL7`: letters, digits, `_` and `-`. It must be unique across all folders | [Section 10](#10-folders-and-verticals) |
| 3 | **Choose the folder**: the shared `definitions` folder or your vertical's, such as `definitions\FinanceReports` | [Section 10](#10-folders-and-verticals) |
| 4 | **Write the SQL**, usually in `sql\`, and try it on the database with sample values. Give every column a name with `AS` | [Section 7](#7-queries) |
| 5 | **Design the template** in Excel, usually in `templates\` | [Section 8](#8-the-excel-template) |
| 6 | **Write the definition** in `<REPORT_ID>.yaml`, usually in `reports\`, with the schema line first | [Section 5](#5-the-report-definition) |
| 7 | **Add names to the environments**: databases, destination folders (unless the report names its own `folder`) and `environment` values, in each `config\application-<env>.yaml` | [Section 11](#11-environments) |
| 8 | **Check:** no marks in IntelliJ, then `--CHECK_CONFIG=true --REPORT_ID=<REPORT_ID>` | [Section 12](#12-check-your-work) |
| 9 | **Run it** on your PC or in dev, with typical values and with values that give no data, and compare the file with the agreed layout | [Section 13](#13-run-a-report) |
| 10 | **Open a pull request.** The dev lead reviews the YAML, the SQL and the template | |
| 11 | **Deploy** the files to the servers' `definitions` folder, and run the check there | [Section 12](#12-check-your-work) |
| 12 | **Create the Control-M job**, and let UAT approve the report | [Section 13](#13-run-a-report) |

---

## 4. A complete example

QSALL7 shows each company's standard premium and surcharges from 1 January to the end of the chosen month. It belongs to the `FinanceReports` vertical.

```
definitions\FinanceReports\
|-- reports\QSALL7.yaml
|-- sql\all7-dwp.sql
|-- sql\all7-surcharge.sql
`-- templates\quicksolver-all7-ytd.xlsx
```

**`reports\QSALL7.yaml`**

```yaml
# yaml-language-server: $schema=../../../schema/report-definition.schema.json
formatVersion: 1
reportId: QSALL7
owner: finance-reports
database:
  datasource: POLICY_DB
  snapshot: true

parameters:
  - { name: REPORT_YEAR,   type: Integer,       source: input,   required: true, min: 2000, max: 2100 }
  - { name: REPORT_MONTH,  type: Integer,       source: input,   required: true, min: 1, max: 12 }
  - { name: RUN_TIMESTAMP, type: LocalDateTime, source: system }
  - { name: YTD_START,     type: LocalDate,     source: derived, expression: "yearStart(REPORT_YEAR)" }
  - { name: YTD_END,       type: LocalDate,     source: derived, expression: "monthEnd(REPORT_YEAR, REPORT_MONTH)" }
  - { name: YTD_THROUGH,   type: String,        source: derived, expression: "format(YTD_END, 'MM/yyyy')" }

datasets:
  dwp:       { query: ../sql/all7-dwp.sql }                                  # premiums, from POLICY_DB
  surcharge: { query: ../sql/all7-surcharge.sql, datasource: SURCHARGE_DB }  # surcharges, from their own database

output:
  template: ../templates/quicksolver-all7-ytd.xlsx
  fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx"
  whenEmpty: FAIL
  textFormats: { date: MM/dd/yyyy, dateTime: "MM/dd/yyyy hh:mm:ss a" }

destination: { target: FINANCE_REPORTS, path: "all7/{REPORT_YEAR}" }
```

- `whenEmpty: FAIL`: a year without any premium or surcharge means that something is wrong, so the run fails instead of sending an empty report.
- `snapshot: true` makes each database's queries see one moment. `POLICY_DB` and `SURCHARGE_DB` have separate snapshots ([Section 7.3](#73-consistent-data-snapshot)).

**`sql\all7-dwp.sql`**, on `POLICY_DB`

```sql
SELECT company_cd                    AS COMPANY_CD,
       SUM(standard_premium)         AS WRITTEN_PREMIUM,
       CAST(dia_rate AS VARCHAR(10)) AS DIA_RATE
FROM   premium
WHERE  premium_month BETWEEN :YTD_START AND :YTD_END
GROUP  BY company_cd, dia_rate
ORDER  BY company_cd
```

**`sql\all7-surcharge.sql`**, on `SURCHARGE_DB`

```sql
SELECT company_cd            AS CO_CODE,
       SUM(surcharge_amount) AS SURCHARGE_AMT,
       surcharge_desc        AS SURCHARGE_TEXT
FROM   surcharge
WHERE  surcharge_month BETWEEN :YTD_START AND :YTD_END
GROUP  BY company_cd, surcharge_desc
ORDER  BY SURCHARGE_AMT DESC
```

**`templates\quicksolver-all7-ytd.xlsx`**

| | A | B | C | D | E |
|---|---|---|---|---|---|
| **1** | QuickSolver-All7 | | | | |
| **2** | Premium and Surcharge YTD Report | | | | |
| **3** | `Run Date: {{RUN_TIMESTAMP}}` | | | | |
| **4** | `YTD Through: {{YTD_THROUGH}}` | | | | |
| **6** | Company Code | Account Name | Standard Premium | Effective DIA Rate | Surcharge |
| **7** | `{{#each dwp}}` | | | | |
| **8** | `{{dwp.COMPANY_CD}}` | DWP | `{{dwp.WRITTEN_PREMIUM}}` | `{{dwp.DIA_RATE}}` | |
| **9** | `{{/each}}` | | | | |
| **10** | `{{#each surcharge}}` | | | | |
| **11** | `{{surcharge.CO_CODE}}` | SURCHARGE | `{{surcharge.SURCHARGE_AMT}}` | | `{{surcharge.SURCHARGE_TEXT}}` |
| **12** | `{{/each}}` | | | | |
| **13** | `{{#unless surcharge}}` | | | | |
| **14** | | `No surcharges for YTD through {{YTD_THROUGH}}` | | | |
| **15** | `{{/unless}}` | | | | |

Column C has the cell format `$#,##0.00`; the codes and texts have the format Text (`@`), so `01` keeps its leading zero.

**`config\application-uat.yaml`** (the parts this report needs)

```yaml
report:
  datasources:
    POLICY_DB:    { url: "jdbc:sqlserver://uat-sql01;databaseName=policy;integratedSecurity=true" }
    SURCHARGE_DB: { url: "jdbc:sqlserver://uat-sql02;databaseName=surcharge;integratedSecurity=true" }
  destinations:
    FINANCE_REPORTS: { folder: "//fileserver/reports/uat/finance" }
```

**Run:** `run-report.bat --REPORT_ID=QSALL7 --REPORT_YEAR=2026 --REPORT_MONTH=10`

**Result:** `//fileserver/reports/uat/finance/all7/2026/quicksolver_all7_ytd_202610_20261102071500.xlsx`. The premiums come first, then the surcharges, each in its query's order, and the marker rows are gone:

| | A | B | C | D | E |
|---|---|---|---|---|---|
| **1** | QuickSolver-All7 | | | | |
| **2** | Premium and Surcharge YTD Report | | | | |
| **3** | Run Date: 11/02/2026 07:15:00 AM | | | | |
| **4** | YTD Through: 10/2026 | | | | |
| **6** | Company Code | Account Name | Standard Premium | Effective DIA Rate | Surcharge |
| **7** | 01 | DWP | $276,528.00 | 2.36 | |
| **8** | 02 | DWP | $280,647.00 | 2.38 | |
| ... | | | | | |
| **12** | 05 | SURCHARGE | $4,367.00 | | Late filing surcharge |
| **13** | 01 | SURCHARGE | $3,368.00 | | Late filing surcharge |
| ... | | | | | |

For a month without surcharges, row 14's message is shown instead of the surcharge rows.

---

## 5. The report definition

| Key | Required | Default | Meaning |
|---|---|---|---|
| `formatVersion` | yes | | always `1` |
| `reportId` | yes | | the report's ID, the same as the file name without `.yaml` |
| `owner` | yes | | the team responsible, such as `finance-reports` |
| `database` | with a query | | the report's database and its settings ([Section 7.4](#74-database-settings)); a report whose data all comes from APIs leaves it out |
| `parameters` | | none | [Section 6](#6-parameters) |
| `datasets` | yes, at least one | | the queries and API calls by name ([Section 7](#7-queries), [Section 7.6](#76-data-from-an-api)) |
| `output` | yes | | the template and file ([Section 8](#8-the-excel-template), [Section 9](#9-file-name-and-destination)) |
| `destination` | yes | | where the file goes ([Section 9](#9-file-name-and-destination)) |

**`output`**

| Key | Required | Default | Meaning |
|---|---|---|---|
| `template` | yes, except for CSV | | the template, relative to the definition, such as `../templates/quicksolver-all7-ytd.xlsx`. A CSV file without one gets the rows as the query gives them ([Section 8.6](#86-csv-files)) |
| `fileName` | yes | | the file's name, ending with `.xlsx` (`.csv` for a CSV file), with parameters such as `{REPORT_YEAR}` |
| `type` | | `EXCEL` | the kind of file: `EXCEL` fills an Excel template, `CSV` a CSV template or writes the rows as they are ([Section 8.6](#86-csv-files)) |
| `maxRows` | | `20000` | the most rows all datasets may have together, at most 1,048,576 (1,000,000 for CSV) |
| `whenEmpty` | | `PRODUCE` | if no dataset has rows: `PRODUCE`, `SKIP` or `FAIL` |
| `textFormats` | | ISO formats | how dates look inside text ([Section 8](#8-the-excel-template)) |
| `csv` | | | only for `type: CSV`: delimiter, encoding and more ([Section 8.6](#86-csv-files)) |

**`destination`**

| Key | Required | Meaning |
|---|---|---|
| `target` | `target` or `folder` | a destination name from the environment's settings, such as `FINANCE_REPORTS` |
| `path` | | with `target`: folders below it, such as `all7/{REPORT_YEAR}` |
| `folder` | `target` or `folder` | a complete folder of the report's own, such as `//fileserver/reports/{REPORT_ENV}/all7` |

**Names** of parameters and datasets use letters, digits and `_`, don't start with a digit, and are each used once; case doesn't matter. `REPORT_ID`, `CONTROLM_ORDER_ID`, `CHECK_CONFIG`, `REPORT_ENV`, `REPORT_HOME` and `REPORT_LOGS` are reserved for the engine.

The engine refuses unknown keys and keys written twice, so a misspelt key is never silently ignored.

---

## 6. Parameters

A parameter is a named value that queries, the template, the file name and the folder can use:

| Where | How you write it |
|---|---|
| SQL | `:REPORT_YEAR` |
| Excel template | `{{REPORT_YEAR}}` |
| `fileName`, `destination.path`, `destination.folder` | `{REPORT_YEAR}` |
| a `derived` expression | `REPORT_YEAR` |

Every parameter has a `name`, a `type` and a `source`. They're **resolved from top to bottom**, so a parameter can only use the parameters above it.

### 6.1 Where the value comes from (`source`)

| `source` | Value comes from | Its own keys |
|---|---|---|
| `input` | Control-M: `--REPORT_YEAR=2025` | `required: true`, or `default` |
| `fixed` | the definition | `value` (required); `overridable: true` lets Control-M pass another one |
| `environment` | `report.parameters` in the environment's settings | |
| `lookup` | a query that gives one row | `query`, or `sql` with the SQL itself (one is required); `datasource` if it isn't the report's |
| `derived` | a calculation from parameters above it | `expression` (required) |
| `system` | the engine | only `RUN_TIMESTAMP`, of type `LocalDateTime` |

```yaml
parameters:
  - { name: REPORT_YEAR,   type: Integer,       source: input, required: true }
  - { name: REPORT_MONTH,  type: Integer,       source: input, required: true, min: 1, max: 12 }
  - { name: COMPANY,       type: String,        source: input, default: "01" }
  - { name: PERIL,         type: Integer,       source: fixed, value: 13 }
  - { name: THRESHOLD,     type: BigDecimal,    source: fixed, value: 1000, overridable: true }
  - { name: REGION_CODE,   type: String,        source: environment }
  - { name: LAST_POSTED,   type: LocalDate,     source: lookup, query: ../sql/last-posted.sql, datasource: SURCHARGE_DB }
  - { name: YEAR_START,    type: LocalDate,     source: derived, expression: "yearStart(REPORT_YEAR)" }
  - { name: RUN_TIMESTAMP, type: LocalDateTime, source: system }
```

- **`input`:** Control-M passes the value. An empty value (`--COMPANY=`) counts as missing. Without `required` or `default`, a missing input has no value: it's `NULL` in SQL and blank in the template.
- **`fixed` with `overridable: true`:** the definition's value is used unless Control-M passes another one. Without it, Control-M can't change the value.
- **`environment`:** the value differs per environment, such as a region code in UAT and in production. Every environment's file must have it:

  ```yaml
  report:
    parameters:
      REGION_CODE: "007"    # in quotes, or YAML turns it into the number 7
  ```

- **`system`:** `RUN_TIMESTAMP` is when the run started, to the second, in the server's time zone.
- **Built in: `REPORT_ID`** is always there, without being declared. Its value is the definition's `reportId`: `{{REPORT_ID}}`, `:REPORT_ID`, `{REPORT_ID}`.

### 6.2 Types

| `type` | Accepts | Example |
|---|---|---|
| `String` | any text; keeps leading zeros | `007` |
| `Integer`, `Long` | whole numbers | `2025` |
| `BigDecimal` | numbers with decimals | `12.5` |
| `Boolean` | `true` or `false`, in any case | `TRUE` |
| `LocalDate` | a date | `2026-10-31` or `20261031` |
| `LocalDateTime` | a date and time | `2026-10-31T14:30:00` |

Spaces around a value are removed. A value that doesn't fit its type stops the run with exit code 3, such as `'abc' is not a whole number`.

In YAML, write values with leading zeros and dates in quotes: `default: "007"`, `value: "2026-01-01"`.

### 6.3 Rules for values

| Key | For | Example |
|---|---|---|
| `min`, `max` | numbers | `min: 1, max: 12` |
| `allowed` | any type: the only values accepted | `allowed: [MA, NH, CT]` |
| `pattern` | `String`: a regular expression for the whole value | `pattern: "[A-Z]{2}"` |
| `multiple: true` | several values; `input`, `fixed` and `environment` only | see below |
| `sensitive: true` | hides the value | see below |

The rules apply whatever the source, so a wrong value in an environment's settings is caught too. All problems with the inputs are reported together, before any query runs.

**Several values (`multiple: true`)**

```yaml
  - { name: STATES, type: String, source: input, required: true, multiple: true, allowed: [MA, NH, CT] }
```

```bat
run-report.bat --REPORT_ID=... --STATES=MA,NH
```

```sql
WHERE state IN (:STATES)
```

- Each value is checked on its own. A value can't contain a comma, and there can be at most 2,000.
- An `input` with several values must be `required` or have a `default`: an empty `IN ()` would silently find nothing.
- To show the values in the template or a file name, derive a text: `join(STATES, '-')`.

**Sensitive values (`sensitive: true`)**, such as a tax number:

- The value is hidden in the log and in the engine's messages.
- It can't be part of a file or folder name.
- A `derived` parameter that uses it must be sensitive too.
- A database's own error message can still contain the value, and so can text written directly in the SQL.

### 6.4 Calculated values (`derived`)

| Function | Gives | Example |
|---|---|---|
| `yearStart(year)`, `yearEnd(year)` | 1 January, 31 December | `yearEnd(REPORT_YEAR)` |
| `quarterStart(year, quarter)`, `quarterEnd(year, quarter)` | the quarter's first and last day | `quarterEnd(REPORT_YEAR, REPORT_QUARTER)` |
| `monthStart(year, month)`, `monthEnd(year, month)` | the month's first and last day | `monthEnd(REPORT_YEAR, REPORT_MONTH)` |
| `format(date, 'pattern')` | a date or date-time as text, with a Java pattern | `format(RUN_TIMESTAMP, 'MM/dd/yyyy hh:mm a')` |
| `join(list, 'separator')` | several values as one text | `join(STATES, ', ')` |

Functions can be nested: `format(quarterEnd(REPORT_YEAR, REPORT_QUARTER), 'MMMM yyyy')` gives `December 2025`. The result must fit the parameter's `type`.

### 6.5 Values from a database (`lookup`)

A lookup runs a query and uses its one row. It runs only after all inputs are correct, and it may use the parameters above it.

```yaml
  - { name: LAST_POSTED, type: LocalDate, source: lookup, query: ../sql/last-posted.sql, datasource: SURCHARGE_DB }
```

```sql
-- sql/last-posted.sql, on SURCHARGE_DB: with one column, the column needs no name
SELECT MAX(surcharge_month) FROM surcharge WHERE YEAR(surcharge_month) = :REPORT_YEAR
```

- The query must give **exactly one row**, and the value can't be `NULL`; otherwise the run stops with exit code 3.
- The value is converted to the parameter's type: `10.00` becomes the `Integer` 10, and a timestamp at midnight becomes a `LocalDate`.
- `datasource` lets the lookup read another database. Later queries on any database can use the value, which is how you pass a value from one database to another: QSALL7's premium query on `POLICY_DB` could stop at `:LAST_POSTED`, the last surcharge month in `SURCHARGE_DB`.

**A short query can be in the definition**, with `sql` instead of `query` ([Section 7.1](#71-sql-in-the-definition-or-in-a-file)):

```yaml
  - { name: LAST_POSTED, type: LocalDate, source: lookup, sql: "SELECT MAX(surcharge_month) FROM surcharge", datasource: SURCHARGE_DB }
```

**One query for several parameters:** give each parameter the same `query`, or exactly the same `sql`, and name each column like its parameter. The query runs once, and each parameter takes its own column, with its own type and rules:

```yaml
  - { name: FIRST_SURCHARGE, type: LocalDate, source: lookup, query: ../sql/surcharge-months.sql, datasource: SURCHARGE_DB }
  - { name: LAST_SURCHARGE,  type: LocalDate, source: lookup, query: ../sql/surcharge-months.sql, datasource: SURCHARGE_DB }
```

```sql
-- sql/surcharge-months.sql, on SURCHARGE_DB
SELECT MIN(surcharge_month) AS FIRST_SURCHARGE, MAX(surcharge_month) AS LAST_SURCHARGE
FROM   surcharge
WHERE  surcharge_month BETWEEN :YTD_START AND :YTD_END
```

The query may only use parameters above the first of them. Other columns are ignored.

---

## 7. Queries

`datasets` lists the report's queries by name. They run in this order, and each keeps its own columns and row order.

```yaml
database:
  datasource: POLICY_DB
  snapshot: true

datasets:
  totals:    { query: ../sql/all7-totals.sql, shape: row }                   # one row: {{totals.WRITTEN_PREMIUM}}
  dwp:       { query: ../sql/all7-dwp.sql }                                  # many rows: {{dwp.COMPANY_CD}}
  surcharge: { query: ../sql/all7-surcharge.sql, datasource: SURCHARGE_DB }  # from another database
```

| Key | Default | Meaning |
|---|---|---|
| `query` | | the SQL file, relative to the definition, such as `../sql/all7-dwp.sql` |
| `sql` | | the SQL itself, instead of `query` |
| `datasource` | the report's | the database |
| `shape` | `rows` | `rows`: any number of rows. `row`: exactly one row, for single values such as a total; otherwise the run fails |

### 7.1 SQL in the definition or in a file

A dataset or lookup has either `query`, a SQL file, or `sql`, the SQL itself:

```yaml
datasets:
  totals:
    sql: |
      SELECT COUNT(DISTINCT company_cd) AS COMPANIES,
             SUM(standard_premium)      AS WRITTEN_PREMIUM
      FROM   premium
      WHERE  premium_month BETWEEN :YTD_START AND :YTD_END
    shape: row
```

Use `sql` for short queries. Keep long ones in files, which open directly in SQL Server tools and can be shared by several reports. Start the block with `|`, which keeps the line breaks. `>` joins the lines, so a `--` comment would hide everything after it; the check refuses that. A one-line query in quotes can't have a `--` comment either.

The rules are the same for both:

- **One `SELECT` query**, which may start with `WITH`. Statements that change data, such as `INSERT`, `UPDATE`, `DELETE`, `EXEC` or `SELECT ... INTO`, are refused. This only catches mistakes: give the database account read access only.
- **Parameters** are written `:NAME`. Values are always sent as query parameters, never put into the SQL text, so a value can't change the query.
- **Several values:** `IN (:STATES)` gets one placeholder per value.
- **Every column needs its own name**, because the template uses it: `SUM(amount) AS TOTAL`. Template names can't contain spaces or hyphens, so write `policy_no AS POLICY_NO`, not `[Policy No]`.
- Comments, a final `;` and a byte-order mark from SQL Server tools are fine.
- A parameter used in the SQL must be declared in the definition; the check reports it otherwise.

### 7.2 Several databases

Each dataset and lookup can name its own `datasource`: QSALL7 reads premiums from `POLICY_DB` and surcharges from `SURCHARGE_DB`. Datasets aren't joined by the engine: the template shows each one where you put it, as QSALL7 shows the surcharge rows below the premium rows. To combine them row by row, for example premium and surcharge of a company on one line, do it in SQL:

- **Same SQL Server instance:** name the other database in the query: `LEFT JOIN SurchargeDB.dbo.surcharge s ON s.company_cd = p.company_cd`.
- **Different servers:** ask a DBA for a linked server or a reporting database.

### 7.3 Consistent data (`snapshot`)

With `snapshot: true` in the `database` block, all queries on one database, lookups included, see the data as it was when the first one started. A total then matches its details even if the data changes during the run. Two databases have separate snapshots: in QSALL7, the premiums and the surcharges are each consistent, but may be read a moment apart.

On SQL Server, a DBA must allow it once per database: `ALTER DATABASE ... SET ALLOW_SNAPSHOT_ISOLATION ON`. Without that, the run fails with SQL Server's message. The check doesn't find this.

### 7.4 Database settings

The `database` block names the report's database and holds its settings. `datasource` is required unless every query names its own, or the report has no query; the environment's `report.database` settings are the defaults for the others ([Section 11](#11-environments)), and each one left out keeps the environment's value.

```yaml
database:
  datasource: POLICY_DB          # required: the database for every query that doesn't name its own
  connectionTimeoutSeconds: 30   # default 15: the longest wait for a connection; after that, exit code 1
  queryTimeoutSeconds: 900       # default 300: the longest time one query may take
  checkTimeoutSeconds: 20        # default 10: the longest wait for a database to answer --CHECK_CONFIG=true
  snapshot: true                 # default false: Section 7.3
```

- The settings apply to every database the report reads, lookups included.
- Each timeout must be at least 1 second; otherwise the run ends with exit code 3.
- Which server and database a name such as `POLICY_DB` stands for stays in the environment's settings, because it differs between DEV, UAT and PROD while the definition is the same everywhere. To read another database, a report or dataset names another `datasource` ([Section 7.2](#72-several-databases)).

### 7.5 Limits and missing data

- **`output.maxRows`** (default 20,000) is the most rows all `rows` datasets may have together. With more, the run fails with exit code 2: a report is never cut short. 20,000 rows of 12 columns work with the default 512 MB of memory. For a higher limit, give Java more memory with `REPORT_JAVA_OPTS`.
- **`output.whenEmpty`** decides what happens if no dataset has rows:

| `whenEmpty` | Result |
|---|---|
| `PRODUCE` (default) | the file is written anyway |
| `SKIP` | exit code 0, without a file |
| `FAIL` | exit code 2 |

`shape: row` datasets count only if the report has nothing else. If only some datasets are empty, the file is always written; the template can show a message for them ([Section 15](#15-recipes)).

### 7.6 Data from an API

A dataset can take its rows from a web API that answers JSON, instead of from a query. A report may mix both.

```yaml
datasets:
  policies: { api: POLICY_API, path: "/v1/policies?year={REPORT_YEAR}&state={STATE}", rows: data.items, dates: [EFFECTIVE_DATE] }
  totals:   { api: POLICY_API, path: "/v1/totals/{REPORT_YEAR}", shape: row }
```

| Key | Default | Meaning |
|---|---|---|
| `api` | | an API name from the environment's settings, such as `POLICY_API` ([Section 11](#11-environments)) |
| `path` | | what follows the API's address: starts with `/`, with parameters as `{NAME}` or `{NAME:format}` |
| `rows` | the whole answer | where the rows are in the answer, as field names joined by dots, such as `data.items` |
| `dates` | none | fields that hold dates as text, so the template gets real dates: `EFFECTIVE_DATE` for `2026-10-31` or `2026-10-31T14:30:00`, `"PAID_ON:dd/MM/yyyy"` for the API's own format |
| `shape` | `rows` | as for a query ([Section 7](#7-queries)) |

The demo report `QUICKSOLVER_DIA_API` is a complete example ([Section 2](#2-set-up-your-pc)).

**The call** is a `GET` with `Accept: application/json`, logged in with HTTP Basic (the user name and password of the API's settings). One call per dataset; pages of an answer aren't followed yet.

**Parameters in the path** are encoded, so a value such as `A&B Ltd` can't change the address. Dates are written `2026-10-31` (and `2026-10-31T14:30:00`) unless a format follows: `{PERIOD_END:yyyyMMdd}`. Several values (`multiple`) are joined with commas. The log shows the address with the values, but `*****` for a `sensitive` parameter. The address itself (`https://...`) is in the settings, never in the definition.

**The answer** must be JSON:

| Answer at `rows` | Rows |
|---|---|
| a list of objects: `[{...}, {...}]` | one per object |
| one object: `{...}` | one |
| `null`, or an empty list | none (see `whenEmpty`, [Section 7.5](#75-limits-and-missing-data)) |
| anything else | the run fails with exit code 2 and says what it found |

- Each field of an object is a column for the template: `{{policies.POLICY_NO}}`. Field names are matched without regard to case; `rows` too.
- Numbers keep every digit: `0.1` stays exactly `0.1`. Text, `true`/`false` and `null` (an empty cell) are kept.
- A nested object or list stays nested: `{{customer.name}}` within `{{#each policies}}`, or `{{#each lines}}` inside it ([Section 8.2](#82-syntax)).
- JSON has no dates: list date fields in `dates`, or the template gets text. A field in `dates` that isn't a date fails the run; `null` is fine, empty text `""` isn't.
- **An API that writes dates its own way:** add the pattern after the name and a colon, in quotes:

  ```yaml
  dates: [EFFECTIVE_DATE, "PAID_ON:dd/MM/yyyy", "CREATED_AT:MM/dd/yyyy hh:mm a", "BOOKED:dd-MMM-yyyy HH:mm XXX"]
  ```

  | Pattern | Reads | Gives |
  |---|---|---|
  | none | `2026-10-31`, `2026-10-31T14:30:00`, `2026-10-31T14:30:00-05:00` | a date, a date and time, or one with its zone |
  | `dd/MM/yyyy` | `31/10/2026` | a date |
  | `yyyyMMdd` | `20261031` | a date |
  | `MM/dd/yyyy hh:mm a` | `10/31/2026 02:30 PM` | a date and time |
  | `dd-MMM-yyyy HH:mm XXX` | `31-Oct-2026 14:30 -05:00` | a date and time in the report's time zone |
  | `HH:mm` | `14:30` | a time |

  - The pattern is a Java pattern, as in `textFormats`. Month names are English, in any case: `Oct`, `OCT`. `hh` needs `a` (AM/PM); `HH` is the 24-hour clock.
  - The text must match the pattern exactly: `31/02/2026` isn't moved to another day, and `2026-10-31` doesn't match `dd/MM/yyyy`. Each fails the run with exit code 2, naming the row, the field and the pattern.
  - The pattern must give a whole date, time, or date and time. `MM/yyyy` (no day) or `dd/MM/yyyy hh:mm` (no AM/PM) gives exit code 3, found by `--CHECK_CONFIG=true`.
  - Each field has one pattern. An API that mixes formats in one field needs fixing at the API, or leave the field out of `dates` and use it as text.
- **`null` and left-out fields:** a field that is `null` is blank in the file, as a database `NULL` is, also with a format such as `{{AMOUNT:0.00}}`; `{{#if AMOUNT}}` counts it as false. Many APIs leave a field out when it is null: a field that some rows have is `null` in the rows without it, also inside nested objects and lists. A name that no row has fails the run with exit code 2 (`Template uses data that is missing`), because it is most likely misspelt in the template.

**What happens when the API fails:**

| Answer | Exit code |
|---|---|
| no connection, a timeout, HTTP 429 or 5xx | tried again (2 more times by default, waiting longer each time); then 1, so Control-M can rerun |
| HTTP 401 or 403 | 3: the login or its rights are wrong; not tried again |
| any other HTTP error, such as 404, or a redirect | 2, with the start of the answer |
| not JSON, rows not where `rows` says, too large, more rows than `maxRows` | 2 |

`--CHECK_CONFIG=true` checks the API names and settings, but doesn't call the APIs.

---

## 8. The Excel template

Design the report in Excel: fonts, borders, number formats, formulas, several sheets, print settings. Then type placeholders where the data goes. Every sheet is filled. The full guide is the [template engine README](../excel-template-engine/README.md); this section covers what you need for reports.

### 8.1 What the template can use

| Data | In the template |
|---|---|
| a parameter | `{{REPORT_YEAR}}` |
| a `rows` dataset | a table row `{{dwp.COMPANY_CD}}`, or a block `{{#each dwp}}` ... `{{/each}}` |
| a `shape: row` dataset | `{{totals.WRITTEN_PREMIUM}}`, anywhere |

Names aren't case-sensitive. Every name must have data: a name without data stops the run with exit code 2, so a misspelt name is never just a blank cell. A value that is `NULL` is blank.

### 8.2 Syntax

| In a cell | Meaning |
|---|---|
| `{{name}}` | a value |
| `YTD Through: {{YTD_THROUGH}}` | values inside text |
| `{{YTD_END:dd/MM/yyyy}}`, `{{AMOUNT:#,##0.00}}` | a value as text in its own format ([Section 8.4](#84-numbers-dates-and-their-formats)) |
| `{{dwp.COMPANY_CD}}` | outside a block: repeats **its whole row** once per row of `dwp`, and moves everything below down |
| `{{#each surcharge}}` ... `{{/each}}` | repeats the rows between; QSALL7 uses one block per dataset |
| `{{#if x}}` ... `{{/if}}` | shows the rows between when `x` has a value: not empty, not `0`, not `false` |
| `{{#unless x}}` ... `{{/unless}}` | shows the rows between when `x` has no value; with a dataset, when it has no rows |
| `{{@root.REPORT_YEAR}}` | a parameter, from inside `#each` when a column has the same name |

- Put each `{{#...}}` and `{{/...}}` marker **alone in a cell, on its own row**. The marker rows are removed from the file.
- One table row repeats for one dataset. Put tables for different datasets below each other, not side by side.
- Placeholders also work in the print header and footer (Page Layout > Page Setup > Header/Footer), and inside quoted text in formulas: `="QuickSolver-All7 through "&"{{YTD_THROUGH}}"`.
- Placeholders aren't filled in sheet names, comments, text boxes or charts.

### 8.3 Formulas

Write ordinary formulas against the template's own rows; they grow to cover every row written. In QSALL7's template, the premium row is row 8 and the surcharge row is row 11, so a grand total below them is `=SUM(C8:C11)`, and a premium-only total is `=SUM(C8:C8)`. To use a value in a formula, give it a cell of its own and refer to that cell.

Formula results are calculated when Excel opens the file.

### 8.4 Numbers, dates and their formats

| Placeholder | Written as | Its look comes from |
|---|---|---|
| alone in its cell: `{{AMOUNT}}` | a real number, date or boolean, which Excel can sort and calculate | the cell's Excel format, such as `#,##0.00` or `mm/dd/yyyy hh:mm AM/PM` |
| inside text: `Run Date: {{RUN_TIMESTAMP}}` | text | `output.textFormats` |
| with its own format, anywhere: `{{YTD_END:dd MMM yyyy}}` | text | the format in the placeholder |

`textFormats` applies to the whole report, one pattern per kind of value. The patterns are Java patterns:

```yaml
output:
  textFormats: { date: MM/dd/yyyy, dateTime: "MM/dd/yyyy hh:mm:ss a", time: "HH:mm" }
```

| Key | For | Default | Example result |
|---|---|---|---|
| `date` | `LocalDate` | `yyyy-MM-dd` | `MM/dd/yyyy` gives `10/31/2026` |
| `dateTime` | `LocalDateTime` | `yyyy-MM-dd HH:mm:ss` | `MM/dd/yyyy hh:mm a` gives `10/31/2026 02:30 PM` |
| `time` | times of day | `HH:mm:ss` | `hh:mm a` gives `02:30 PM` |

`HH` is the 24-hour clock, `hh` the 12-hour clock, and `a` adds AM/PM. The text of `a` comes from the server's language settings.

**A placeholder's own format** is written after a colon, as in CSV templates:

| Template | Written |
|---|---|
| `Through {{YTD_END:dd MMM yyyy}}` | `Through 31 Oct 2026` |
| `Total: {{totals.WRITTEN_PREMIUM:#,##0.00}}` | `Total: 230,000.50` |
| `{{YTD_END:MM/yyyy}}` alone in a cell | the text `10/2026` |
| footer `Report for {{YTD_END:MMMM yyyy}}` | `Report for October 2026` |
| formula `="As of " & "{{YTD_END:dd/MM/yyyy}}"` | `As of 31/10/2026` |

- **Numbers** take `0`, `0.00`, `#,##0.00` or `0.###`, rounded half up, with an optional `$` in front: `$#,##0.00` gives `$1,250.50`, and `-$1,250.50` for a negative amount. **Dates** take a Java pattern, as `textFormats` does; the placeholder's format wins over `textFormats`. Month and day names come from the server's language settings.
- **The result is always text**, also alone in a cell: Excel can't add it up, and it sorts as text. For a number or date that Excel can sort and calculate with, leave the format out and format the cell in Excel.
- In a formula, put a formatted placeholder **inside quotes**. Outside them, as in `=SUM({{AMOUNT:0.00}}, 1)`, it would turn a number into text, so the template is refused.
- An empty value (`NULL`) stays empty.
- **Mistakes:** a misspelt format, such as `{{YTD_END:yyyy-ll}}`, or a name or marker that isn't valid, such as `{{1YEAR}}`, `{{COMPANY CD}}` or `{{#if}}`, gives exit code 3 with its sheet and cell, found by `--CHECK_CONFIG=true` and by a run before any query. A format on text, or a date format with hours on a `LocalDate`, is found when the file is filled: exit code 2, with the cell.

### 8.5 What doesn't move with the rows

Data validation, pictures, charts, Excel tables (Insert > Table) and page breaks stay where they are when rows are added. Place them above the repeating rows or on another sheet. Merged cells, conditional formatting and comments do move.

### 8.6 CSV files

For a CSV file, set `type: CSV` and write the template as a text file, such as `templates\quicksolver-all7-ytd.csv.tmpl`. It looks like the file it produces, with the same placeholders as an Excel template ([Section 8.2](#82-syntax)), a line in the place of a row. The template engine fills it; its README has the full guide to [CSV templates](../excel-template-engine/README.md#7-csv-templates).

```
H,QUICKSOLVER_ALL7,{{YTD_START:yyyyMMdd}},{{YTD_END:yyyyMMdd}}
Record,Company,Written premium,DIA rate
{{#each dwp}}
D,{{COMPANY_CD}},{{WRITTEN_PREMIUM:0.00}},{{DIA_RATE}}
{{/each}}
T,{{totals.COMPANIES}},{{totals.WRITTEN_PREMIUM:0.00}},
```

```
H,QUICKSOLVER_ALL7,20260101,20261031
Record,Company,Written premium,DIA rate
D,01,276528.00,2.36
D,02,280647.00,2.38
T,2,557175.00,
```

| In the template | Meaning |
|---|---|
| `{{REPORT_YEAR}}` | a parameter, anywhere |
| `{{#each dwp}}` ... `{{/each}}` | each on a line of its own; the lines between them are written once per row, and `{{COMPANY_CD}}` there is the row's column |
| `D,{{dwp.COMPANY_CD}},{{dwp.DIA_RATE}}` | outside a block: the line is written once per row of `dwp`, and not at all when it has none |
| `{{totals.COMPANIES}}` | a column of a `shape: row` dataset, anywhere |
| `{{WRITTEN_PREMIUM:0.00}}` | with a format: `0.00`, `#,##0.00` or `$#,##0.00` for numbers, a Java pattern such as `MM/dd/yyyy` for dates |
| `{{#if x}}`, `{{#unless x}}` | as in Excel: `{{#unless dwp}}` ... `{{/unless}}` writes a line such as `No data` when `dwp` has no rows |
| `Run Date: {{RUN_TIMESTAMP:MM/dd/yyyy hh:mm a}}` | text and placeholders in one field: `Run Date: 11/02/2026 07:15 AM` |
| any other text | written as it is: headings, a trailer, blank lines |

**Rules**

- The engine quotes a field with a placeholder when its result holds the delimiter, a quote or a line break, and doubles its quotes (RFC 4180), so a value can never shift the columns.
- **Your own text** may hold the delimiter only inside quotes around the whole field: `"Premium, USD"` or `"Through {{YTD_END:MM/dd/yyyy}}, in USD"`. Quotes that you write around a field are kept in the file.
- A number is never written in scientific notation. A date without a format uses `textFormats`. `NULL` is an empty field. A parameter with several values gives them joined with `,`, in one quoted field.
- A name that is not a parameter, a dataset or, at run time, a column stops the run, never just an empty field. Mistakes in the template's form, and names that are neither a parameter nor a dataset, are found before any query runs, with their line number (exit code 3). A column is only known when its query has run: a missing one gives exit code 2.
- **Formulas:** a text value starting with `=`, `+`, `-` or `@` gets a `'` first, so that Excel does not run it when someone opens the file. Numbers are never changed. A field that your template itself starts with one of these, such as `="{{COMPANY_CD}}"`, is left alone: it is your formula. Turn this off with `protectFormulas: false` for a file that goes to another system rather than to a person.

**Settings**, all optional:

```yaml
output:
  type: CSV
  template: ../templates/quicksolver-all7-ytd.csv.tmpl
  fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}.csv"
  csv: { delimiter: ",", encoding: UTF-8, bom: false, lineEnding: CRLF, protectFormulas: true }
```

| Key | Default | Choices |
|---|---|---|
| `delimiter` | `,` | `,` `;` `\|` or `TAB` |
| `encoding` | `UTF-8` | `UTF-8` or `windows-1252`; a value that windows-1252 can't hold stops the run with exit code 2 |
| `bom` | `false` | `true` writes a UTF-8 byte-order mark first, so that Excel shows accents correctly; only for UTF-8 |
| `lineEnding` | `CRLF` | `CRLF` or `LF` |
| `protectFormulas` | `true` | `false` writes text values exactly as they are |

All rows are read before the file is written, as for Excel: `maxRows` can be up to 1,000,000, and a large file needs more memory in `REPORT_JAVA_OPTS`. The demo report `QUICKSOLVER_ALL7_CSV` is a complete example.

**Without a template.** When the file is just the query's rows, leave `template` out. The engine writes a header line with the query's column names, then one line per row with the values in the same order:

```yaml
datasets:
  rows: { query: ../sql/quicksolver-peril13-qtr.sql }
output:
  type: CSV
  fileName: "quicksolver_peril13_{REPORT_YEAR}Q{REPORT_QUARTER}.csv"
  textFormats: { date: MM/dd/yyyy }
```

```
COMPANY_CODE,NAIC_NO,POLICY_NO,...,EFFECTIVE_DATE,...,STANDARD_PREMIUM
01,12345,P-1001,...,10/01/2025,...,1250.00
```

- The report has **one dataset**, from a **query**, with shape `rows`. Anything else stops the run with exit code 3: a heading, a trailer or totals need a template, and so does an API's answer, whose values can be nested.
- The header is the column names as the query gives them, so name them with `AS` in the SQL: `holder_name AS "Holder name"`.
- Values are written as placeholders without a format are: `NULL` is an empty field, a number is never in scientific notation, a date uses `textFormats`. Quoting, formula protection and the `csv` settings are the same as with a template. To format a value, do it in SQL, such as `CAST(amount AS DECIMAL(12,2))` or `CONVERT(char(8), effective_date, 112)` for `20251001`, or use a template.
- Without rows, the file has the header only (with `whenEmpty: PRODUCE`).

The demo report `QUICKSOLVER_PERIL13_CSV` is an example.

---

## 9. File name and destination

```yaml
output:
  fileName: "quicksolver_all7_ytd_{REPORT_YEAR}{REPORT_MONTH:00}_{RUN_TIMESTAMP:yyyyMMddHHmmss}.xlsx"
destination: { target: FINANCE_REPORTS, path: "all7/{REPORT_YEAR}" }
```

| In `fileName` or `path` | Gives |
|---|---|
| `{REPORT_YEAR}` | the value |
| `{REPORT_MONTH:00}` | a number with leading zeros: `04`, so `202604` sorts before `202610` |
| `{RUN_TIMESTAMP:yyyyMMdd}` | a date with a Java pattern; a date-time is `yyyyMMddHHmmss` without one |
| `{REPORT_ID}` | the report ID |
| `{REPORT_ENV}` | the environment, such as `uat` |

- `fileName` ends with `.xlsx`, or `.csv` for a CSV file, and has no folders. Sensitive parameters and parameters with several values can't be used; for a list, derive a text with `join(STATES, '-')`.
- `target` names a destination folder in the environment's settings. Each report can have its own.
- `path` adds folders below it. Missing folders are created. A path can't leave its destination: `..` is refused.
- Instead of `target`, a report can name its own complete folder, so a new report or path needs no change to the environments' settings:

  ```yaml
  destination: { folder: "//fileserver/reports/{REPORT_ENV}/finance/all7/{REPORT_YEAR}" }
  ```

  - Use `{REPORT_ENV}`: the same definition runs in every environment, and without it UAT would write into production's folder. It may also be part of the server or share, as in `//reports-{REPORT_ENV}/finance`.
  - The folder starts with a complete path, `D:/...` or `//server/share/...`, before its first other parameter. The same rules as `path` hold after it: missing folders are created, and `..` is refused.
  - Use `target` or `folder`, not both, and `path` only with `target`.
  - An environment can limit where definitions write with `allowed-folders` ([Section 11](#11-environments)). `--CHECK_CONFIG=true` checks the folder's fixed start (up to its first parameter other than `{REPORT_ENV}`): that it is allowed and that files can be created there.
- A value that can't be part of a Windows name, such as one containing `\`, `/` or `:`, stops the run with exit code 3, and so does a parameter without a value.
- A file with the same name is replaced, so a rerun corrects a report. Add `{RUN_TIMESTAMP:...}` to keep every run's file instead.

---

## 10. Folders and verticals

The engine finds every `<REPORT_ID>.yaml` below the `definitions` folder, **at any depth**. All of these layouts work, side by side:

```
definitions\
|-- reports\  sql\  templates\           shared, folder per kind of file
|-- FinanceReports\                     a vertical
|   |-- reports\QSALL7.yaml
|   |-- sql\all7-dwp.sql
|   |-- sql\all7-surcharge.sql
|   |-- templates\quicksolver-all7-ytd.xlsx
|   |-- QSPERIL13\                      a folder per report
|   |   |-- QSPERIL13.yaml
|   |   |-- peril13.sql
|   |   `-- peril13.xlsx
|   `-- quicksolver\reports\QSALL8.yaml  nested folders
`-- claims\
    `-- reports\  sql\  templates\
```

**Paths are relative to the definition's own file**, like links in a web page:

| Definition | Writes | Means |
|---|---|---|
| `FinanceReports\reports\QSALL7.yaml` | `../sql/all7-dwp.sql` | `FinanceReports\sql\all7-dwp.sql` |
| `FinanceReports\QSPERIL13\QSPERIL13.yaml` | `peril13.sql` | `FinanceReports\QSPERIL13\peril13.sql`, next to it |
| `FinanceReports\quicksolver\reports\QSALL8.yaml` | `../../sql/all7-dwp.sql` | `FinanceReports\sql\all7-dwp.sql` |
| `reports\SHARED.yaml` | `../templates/shared.xlsx` | `templates\shared.xlsx` |

- A **vertical** is the folder directly below `definitions` that holds the report, such as `FinanceReports` for every report above in it, however deep. Nothing needs to be configured.
- A vertical's report can only use files inside its vertical's folder. A path that leaves it, such as `../../claims/sql/x.sql`, stops the run with exit code 3, so one team can't break another team's report.
- A **shared** report is one directly in `definitions`, or below its `reports`, `sql` or `templates` folders. It can use any file in the `definitions` folder, but none outside it.
- A **report ID is unique across all folders**, because Control-M passes only the ID. If two folders have the same ID, both reports stop with exit code 3, and the check lists it.
- Only `.yaml` files are reports; `.yml` is ignored. Every `.yaml` below `definitions` is read as a report, so keep other YAML files out of it.
- Folders whose name starts with `.`, such as `.git` or `.idea`, are skipped.
- Each vertical's team can own its folder in Git, with `CODEOWNERS`: `/definitions/FinanceReports/ @finance-report-leads`.

---

## 11. Environments

A definition only uses names: `POLICY_DB` and `SURCHARGE_DB` for databases, `FINANCE_REPORTS` for a folder, and `environment` parameters. Each environment's settings say what the names stand for, so the same definition runs unchanged in dev, UAT and production.

| File in `config` | Holds |
|---|---|
| `application.yaml` | what is the same everywhere, such as the definitions folder |
| `application-local.yaml` | your PC: H2 and the `demo` reports |
| `application-dev.yaml`, `-uat.yaml`, `-prod.yaml` | each environment's databases, folders and values |

```yaml
# config\application-uat.yaml
report:
  datasources:
    POLICY_DB:
      url: "jdbc:sqlserver://uat-sql01;databaseName=policy;integratedSecurity=true"
    SURCHARGE_DB:
      url: "jdbc:sqlserver://uat-sql02;databaseName=surcharge;integratedSecurity=true"
  destinations:                       # complete paths; also //server/share/folder
    FINANCE_REPORTS: { folder: "//fileserver/reports/uat/finance" }
    CLAIMS_REPORTS:  { folder: "D:/reports/uat/claims" }
  allowed-folders:                    # optional: the only folders a definition's own destination.folder may be below
    - "//fileserver/reports/uat"
  parameters:                         # values of "environment" parameters
    REGION_CODE: "007"
```

- `${report.home}` stands for the engine's folder, the one with `config` and `logs`.
- **`allowed-folders`** limits the folders that definitions name themselves (`destination.folder`, [Section 9](#9-file-name-and-destination)): a report's folder must be below one of them, or the definition check and `--CHECK_CONFIG=true` fail with exit code 3. Each is a complete path. Leave it out, or empty, to allow any folder. Without it, a definition from any team's repository can write wherever the engine's account may, and replace a file of the same name there, so set it at least in production. A new report under a listed folder needs no change here.
- **Database settings** have built-in defaults, which every report uses unless its own `database:` block changes them ([Section 7.4](#74-database-settings)). An environment can change the defaults:

  ```yaml
  report:
    database:
      connection-timeout: 15s   # the longest wait for a connection; after that the run ends with exit code 1
      query-timeout: 300s       # the longest time one query may take
      check-timeout: 10s        # the longest wait for a database to answer --CHECK_CONFIG=true
      snapshot: false           # all queries on one database see the same moment
  ```

  Each timeout must be at least `1s`; otherwise the engine doesn't start.
- **How the engine logs in** is chosen per data source:
  - **Integrated security** (recommended): `integratedSecurity=true` in the address. The engine uses the account it runs as. The server needs the SQL Server driver's `mssql-jdbc_auth` DLL on its path, and the service account needs read access.
  - **User name and password:** for a database that the service account can't use. Leave `integratedSecurity=true` out of the address and add:

    ```yaml
    report:
      datasources:
        SURCHARGE_DB:
          url: "jdbc:sqlserver://uat-sql02;databaseName=surcharge;encrypt=true"
          username: report_reader
          password: ${SURCHARGE_DB_PASSWORD}   # from an environment variable of the server
    ```

    Give the password through an environment variable, never in the file: the settings are in Git. A variable that isn't set stops the engine with exit code 3 and names it. A password in the address is refused. The log shows the user name, never the password. A wrong password fails the run with exit code 1, like any failed connection.
- **APIs** ([Section 7.6](#76-data-from-an-api)) are named like databases:

  ```yaml
  report:
    apis:
      POLICY_API:
        url: "https://uat-api.example.com/policy"   # https; http only for localhost
        username: report_reader
        password: ${POLICY_API_PASSWORD}            # from an environment variable of the server
        connect-timeout: 10s                        # default 10s
        read-timeout: 60s                           # default 60s: the longest wait for the answer
        max-response-size: 50MB                     # default 50MB: a larger answer fails the run
        retries: 2                                  # default 2, at most 5: tries after a temporary failure
        retry-wait: 2s                              # default 2s, doubled before each further try
  ```

  The same rules hold for the password as for a database. Leave `username` and `password` out for an API without a login. The address can't hold a login, `?` or `#`. Redirects aren't followed, so a login is never sent to another address.

**Which environment runs:** `REPORT_ENV` chooses the file; `uat` reads `application-uat.yaml`.

| Server | Set `REPORT_ENV` |
|---|---|
| runs one environment, such as production | as a system variable on the server: `setx REPORT_ENV prod /M`, then restart the Control-M agent. A job that asks for another environment is refused |
| runs several, such as dev and UAT | not on the server; each job passes `--REPORT_ENV=uat` |

Without an environment, or without its file, nothing runs (exit code 3). Install only the files a server may use: without `application-prod.yaml`, no job on that server can reach production.

On a shared server, dev and UAT use the same `definitions` folder, so a changed report reaches both at once. For a folder per environment, set `definitions-folder: ${report.home}/definitions/${report.env}` in `application.yaml`.

---

## 12. Check your work

| Check | Finds | When |
|---|---|---|
| **IntelliJ** (the schema) | unknown or misspelt keys, missing keys, wrong values, keys that don't belong to a parameter's source or type | while you type |
| **`--CHECK_CONFIG=true`** | everything else in the definition: SQL files, templates and the formats in their placeholders, parameter names in SQL and templates, the order of parameters, the environment's values, the connection to each database, write access to each destination, and that a report's own folder is allowed | before every pull request, and after every deployment |
| **A run** | everything that needs data: wrong tables and columns, row counts, names inside repeated template rows | on your PC and in dev |

```bat
run-report.bat --CHECK_CONFIG=true                          rem every report
run-report.bat --CHECK_CONFIG=true --REPORT_ID=QSALL7       rem one report
run-report.bat --CHECK_CONFIG=true --REPORT_ENV=uat         rem on a server that runs several environments
```

The check produces no files and runs no queries. Its exit code is `0`, or `3` with every problem listed. Each database and folder is tried once, however many reports use it.

---

## 13. Run a report

```bat
run-report.bat --REPORT_ID=QSALL7 --REPORT_YEAR=2026 --REPORT_MONTH=10 --CONTROLM_ORDER_ID=0a1b2
```

**Arguments** are all written `--NAME=value`:

| Argument | Meaning |
|---|---|
| `--REPORT_ID` | the report; required |
| the report's `input` parameters | such as `--REPORT_YEAR=2026 --REPORT_MONTH=10`; a value with spaces needs quotes: `"--NAME=two words"` |
| `--CONTROLM_ORDER_ID` | optional; written to every log line |
| `--REPORT_ENV` | only on a server that runs several environments |
| `--REPORT_HOME` | optional; the engine's home folder for this job, the one with `config` and `logs`: the complete path of an existing folder, without a `\` at the end. It wins over the variable `REPORT_HOME` |
| `--REPORT_LOGS` | optional; the folder for this job's log file ([Section 14](#14-logs)): a complete path, such as `E:\report-logs\finance`, without a `\` at the end. It wins over the variable `REPORT_LOGS` |
| `--CHECK_CONFIG=true` | check instead of producing a report |

A name that isn't one of the report's inputs, or that is given twice, stops the run with exit code 3.

**The Control-M job** runs `run-report.bat` with the report's values, usually from Control-M variables, and uses the exit code: rerun on `1`, alert on `2` and `3`.

**`run-report.bat`** can be changed with these environment variables:

| Variable | Default |
|---|---|
| `REPORT_HOME` | the batch file's folder: the one with `config`, `definitions` and `logs`. A job can pass `--REPORT_HOME` instead |
| `REPORT_LOGS` | `logs` in the home folder. A job can pass `--REPORT_LOGS` instead |
| `REPORT_JAR` | `report-engine.jar` next to the batch file |
| `REPORT_JAVA_OPTS` | `-Xmx512m` |
| `JAVA_HOME` | `java` from the path |

**Installed on a server:**

```
report-engine\
|-- run-report.bat
|-- report-engine.jar
|-- config\
|   |-- application.yaml
|   `-- application-uat.yaml      only the environments this server may run
|-- definitions\
`-- logs\                         created by the engine, unless REPORT_LOGS names another folder
```

---

## 14. Logs

Each run writes one file in `logs`, such as `QSALL7_20261102-071500_9f2c1a7b.json`, with one JSON object per line in Elastic's format. `REPORT_LOGS`, as a variable of the server or an argument of the job, names another folder, also on a share: `//server/share/folder`. The engine creates it if it is missing; each run still has its own file, so several jobs, reports and verticals can use the same folder. The console shows the same lines as text, each with the run's IDs in brackets (the fields in the table below):

```text
2026-11-02 07:15:01 INFO  [trace.id=9f2c1a7b..., span.id=4f1c9a0e2b7d6c35, report.step=query dwp, report.id=QSALL7, controlm.order_id=0A1B2] Dataset dwp: 1204 rows in 0.8 s
```

A run's log shows:

- the account, computer and environment
- the inputs from Control-M, then every parameter with its value and source
- each query before it runs: SQL file (or `sql in the definition`), database, values and SQL text, so a failed query is logged too. For QSALL7, that's `all7-dwp.sql` on `POLICY_DB` and `all7-surcharge.sql` on `SURCHARGE_DB`
- row counts, columns and times
- the template, destination and file
- the template engine's summary, such as `Excel template rendered: 1 sheet, 17 rows in 2021 ms` or `CSV table written: 12 columns, 50 rows in 25 ms (UTF-8 with BOM)` (logger `com.tx.template`, level `info` in `application.yaml`; set it to `debug` for each sheet's blocks and row counts)

Report data isn't logged, and `sensitive` values are hidden. Only the JSON file has stack traces.

| Field | Identifies |
|---|---|
| `service.environment` | the environment |
| `report.id` | the report |
| `trace.id` | this run; also in error messages |
| `span.id`, `report.step` | the step, such as `query surcharge` |
| `controlm.order_id` | the Control-M order, if passed; letters, digits, `_` and `-` only |

---

## 15. Recipes

**A quarter or month from the year and its number**

```yaml
  - { name: PERIOD_START, type: LocalDate, source: derived, expression: "monthStart(REPORT_YEAR, REPORT_MONTH)" }
  - { name: PERIOD_END,   type: LocalDate, source: derived, expression: "monthEnd(REPORT_YEAR, REPORT_MONTH)" }
```

**Year to date,** as in QSALL7: `yearStart(REPORT_YEAR)` to `monthEnd(REPORT_YEAR, REPORT_MONTH)`.

**A title with the period's name:** a `derived` `String` with `format(YTD_END, 'MMMM yyyy')`, then `{{PERIOD_NAME}}` in the template. QSALL7 does this with `format(YTD_END, 'MM/yyyy')` for `YTD Through: 10/2026`.

**A total that matches its details:** `snapshot: true`, a `shape: row` dataset for the total, and a `rows` dataset for the details.

**A message when a table is empty,** as QSALL7 does for surcharges:

| | A | B |
|---|---|---|
| **1** | `{{#each surcharge}}` | |
| **2** | `{{surcharge.CO_CODE}}` | `{{surcharge.SURCHARGE_AMT}}` |
| **3** | `{{/each}}` | |
| **4** | `{{#unless surcharge}}` | |
| **5** | `No surcharges for YTD through {{YTD_THROUGH}}` | |
| **6** | `{{/unless}}` | |

**A table that disappears when it is empty:** put its heading and its `{{#each}}` block inside `{{#if surcharge}}` ... `{{/if}}`.

**One table from two queries, even on two databases:** put two `{{#each}}` blocks directly below each other, as QSALL7 does with `dwp` from `POLICY_DB` and `surcharge` from `SURCHARGE_DB`.

**A run date with AM/PM:** `textFormats: { dateTime: "MM/dd/yyyy hh:mm a" }`, or the cell format `mm/dd/yyyy hh:mm AM/PM` for `{{RUN_TIMESTAMP}}` alone in a cell.

**A value from one database in a query on another:** a `lookup` with `datasource: SURCHARGE_DB`, then `:LAST_POSTED` in the query on `POLICY_DB` ([Section 6.5](#65-values-from-a-database-lookup)).

**A value that differs per environment:** a parameter with `source: environment`, and its value in each environment's settings.

**Only some states, chosen by Control-M:** `multiple: true` and `allowed`, then `IN (:STATES)` ([Section 6.3](#63-rules-for-values)).

**A folder per year:** `destination: { target: FINANCE_REPORTS, path: "all7/{REPORT_YEAR}" }`.

**The report ID in the title:** `{{REPORT_ID}}`.

**A report produced only when there is data:** `whenEmpty: SKIP`. QSALL7 uses `FAIL` instead, because no data means something is wrong.

---

## 16. Troubleshooting

| Message, or what you see | Cause and fix |
|---|---|
| `There is no report X` | No `X.yaml` anywhere below the definitions folder. Check the file name, and that no folder on the way starts with `.` |
| `The report ID X is used more than once` | Two folders have `X.yaml`. Rename one |
| `... must be a file in the folder of X` | The path leaves the vertical, or is written relative to the wrong folder. Paths start from the definition's own folder: from `reports\`, write `../sql/...` |
| `X is not an input parameter of this report` | Control-M passes a name the definition doesn't have as `input`, or a `fixed` one without `overridable` |
| `X: is required` | Control-M passed no value, or an empty one |
| `'abc' is not a whole number`, `... is not a date` | The value doesn't fit the type ([Section 6.2](#62-types)) |
| `uses :X, which is not a parameter defined above` | Declare `X`, or move it above the parameter or query that uses it |
| `report.parameters.X is not in this server's settings` | An `environment` parameter has no value in this environment's file |
| `must give one row, but gave none` or `several` | A lookup or `shape: row` dataset; fix the query |
| `gives the columns ..., but none is called X` | A lookup with several columns; name one `AS X` |
| `gave no value (NULL)` | A lookup found `NULL`; use `COALESCE` or fix the data |
| `Column 2 of dataset dwp has no name` | Add `AS NAME` to the column |
| `must be a SELECT query`, `must only read data` | The SQL has another statement in it |
| A template name without data, exit code 2 | A misspelt name in the template, or a column the query doesn't give. From an API: no row of the answer has the field; check its spelling in the logged `Fields` |
| `has a format but is outside quotes in a formula`, exit code 3 | A formatted placeholder makes text, which a calculation can't use. Put it inside quotes, or leave the format out |
| `is neither a number format such as 0.00 nor a date format`, exit code 3 | The format in the placeholder is misspelt ([Section 8.4](#84-numbers-dates-and-their-formats)) |
| `a format is only for numbers and dates`, exit code 2 | The placeholder's value is text. Leave the format out, or convert the column in SQL |
| `is '...', not a date in the pattern ...`, exit code 2 | The API sent a date in another format than the field's pattern in `dates`. Fix the pattern to match what the API sends |
| `is not a placeholder`, `must be alone in its cell`, `has a {{ without its }}`, exit code 3 | A space or hyphen in the name, a marker such as `{{#each dwp}}` next to other text, or a missing `}}` |
| A total is too small | Its range must include the template's repeating rows: `SUM(C8:C11)` for QSALL7's premium and surcharge rows |
| `The query of ... failed: ...` | SQL Server's own message follows; run the logged SQL on the database with the logged values |
| `REPORT_ENV is not set` | Set it on the server, or pass `--REPORT_ENV` on a shared server ([Section 11](#11-environments)) |
| `REPORT_HOME is '...'; it must be the complete path of an existing folder` | The job's `--REPORT_HOME` is wrong, or the engine's account can't see that folder. This run's log is in the server's own home folder |
| `REPORT_LOGS is '...'; it must be the complete path of a folder ...` | The path isn't complete, or the engine's account can't create the folder or write to it. This run's log is in `logs` in the home folder |
| `the job asks for environment dev, but this server only runs uat` | The job's `--REPORT_ENV` differs from the server's |
| `Failed to get driver instance for jdbcUrl=jdbc:h2...` in IntelliJ | Tick the Maven profile `demo` and reload Maven |
| Too many rows, exit code 2 | Raise `maxRows` and the memory in `REPORT_JAVA_OPTS`, or narrow the query |
| `This server has no API X (report.apis)` | The environment's settings don't name the API; add it ([Section 11](#11-environments)) |
| `API X refused the login ... (HTTP 401)` | Wrong user name or password, or the login lacks rights (403). Check the variable on the server |
| `API X answered HTTP 404 ...` | The path is wrong, or the API has nothing for these values; the log shows the address called |
| `the answer has no data (rows: data.items)` | The answer looks different from `rows`; call the logged address yourself and look at its JSON |
| `API X failed ... after 3 tries` | The API was down or slow; exit code 1, so Control-M can rerun. Raise `read-timeout` if it is only slow |

For any failed run, find its `trace.id` in the console or Control-M output, and open the log file with that ID in its name.

---

## 17. What isn't possible yet

| Not possible | Instead, today |
|---|---|
| delivery to several places, SFTP | planned for later milestones |
| your own Java code on the rows | SQL for the data, the template for its presentation |
| a lookup that gives a list for `IN (...)` | a join in SQL, or `multiple` on an `input` |
| joining rows from two databases in the engine | join in SQL on the same instance, or a linked server |
| an API with pages, a POST, a login other than HTTP Basic (OAuth, API key) | one `GET` per dataset with HTTP Basic |
| joining an API's rows with a query's | each dataset stands alone in the template |
| repeating columns or sheets | only rows repeat |

---

## 18. For engine developers

**Build and test:** `mvn -Pdemo package` runs every test against H2 in SQL Server mode. `mvn package` builds the jar for the servers, without H2.

**Test data:** every test uses the QuickSolver All7 YTD report and its data: the `premium` and `surcharge` tables, the datasets `dwp`, `surcharge` and `totals`, and the parameters `REPORT_YEAR`, `REPORT_MONTH` and `YTD_START` to `YTD_THROUGH`. `EngineFixture` sets it up, with copies of the demo's templates in `src/test/resources/templates`. A test that needs a different template changes a cell of that copy (`templateCells`). The schema is tested with every definition in `src/test/resources/definitions`; add a `.yaml` file there to have it checked too. No test needs the `demo` folder. When a demo template changes, copy it there too, and to the template engine's `src/test/resources/templates`: its tests (`All7`) use the same report.

**The schema** (`schema/report-definition.schema.json`) must change with the definition format. `ReportDefinitionSchemaTest` fails if a key or choice is missing, or if the schema and the engine disagree about a mistake. In its patterns, write a backslash as `\x5C`: IntelliJ misreads an escaped one. Declare each key once, in its block's `properties`, and write every rule between keys as `not` (no `if`/`then`/`else`, `oneOf` or `anyOf` outside a `not`): IntelliJ suggests keys and values from every branch, whatever the data. The test checks this too.

**Temporary folders:** Windows sometimes holds a file a test has just written (a virus scanner, the search indexer), and the test's `@TempDir` folder cannot be deleted at once. `RetryingTempDirDeletion` (set in `src/test/resources/junit-platform.properties`) tries again for up to 10 seconds. If the folder is still held after that, it stays in the temp folder with a `[WARN]` line, and the test does not fail.

**Extension points:**

| Interface | Today | Chosen by |
|---|---|---|
| `ReportDefinitionStore` | YAML files | `report.definition-store`, default `yaml` |
| `ResourceStore` (SQL and templates) | files | `report.resource-store`, default `files` |
| `DataSourceProvider` | the environment's settings | |
| `ReportWriter` | Excel template, CSV template (or a CSV file of one query's rows, `CsvTable`), all written by the template engine | `output.type` in the definition |
| `LookupQuery` | a query on a database | |
| `ApiDatasetReader` | a `GET` with HTTP Basic, JSON rows (`JsonRows`), the path filled by `ApiPath` | `api` in a dataset |

`DatabaseStores` in the tests shows both stores working from database tables.

**Code:** classes log with Lombok's `@Slf4j` (`lombok.config` names the field `log`); Lombok runs only while compiling and isn't in `engine.jar`. `ReportEngineApplication` is the exception: it gets its logger inside `run`, because a static logger would start Logback before `main` has set the properties its log file needs. The compiler checks Javadoc (`-Xdoclint:all,-missing`), so a broken `{@link}` or a wrong `@param` name fails the build. Javadoc says in a sentence what a class or method does; `//` comments say why.

**The template engine** (`com.tx.template:template-engine`) knows templates and data; this project knows reports. A writer builds the data (`ReportWriter.templateData`), maps the definition's settings to the engine's options, and maps the engine's errors to exit codes: `TemplateSyntaxException` gives 3, any other `TemplateException` gives 2. `CsvTemplateNames` checks a CSV template's names against the definition before any query runs. A query's rows come as `QueryRows`, which also has the query's columns, so a CSV file without a template has its header even without rows.
