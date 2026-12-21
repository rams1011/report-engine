package com.tx.report.definition.yaml;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.tx.report.DatabaseSettings;
import com.tx.report.EngineSettings;
import com.tx.report.definition.ReportDefinition;
import com.tx.report.definition.ReportDefinitionStore;
import com.tx.report.definition.SqlSource;
import com.tx.report.parameter.ParameterSource;
import com.tx.report.parameter.ParameterType;
import com.tx.report.run.ReportException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Reads report definitions from {@code <REPORT_ID>.yaml} files at any depth below the definitions folder, skipping
 * hidden folders. A report names its SQL and template relative to its own file, and they must stay in its vertical:
 * the folder directly below the definitions folder, such as {@code finance}. A report outside any vertical is shared
 * and can use any file. A report ID must be unique, because Control-M passes only the ID.
 */
@Component
@ConditionalOnProperty(name = "report.definition-store", havingValue = "yaml", matchIfMissing = true)
class YamlReportDefinitionStore implements ReportDefinitionStore {

    private static final String EXTENSION = ".yaml";
    /** The only {@code formatVersion} this engine reads. */
    private static final int FORMAT_VERSION = 1;

    /** Fails on unknown and duplicate keys, so a misspelt key is reported. */
    private static final YAMLMapper YAML = YAMLMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    /** Folders of the shared layout, which are never a vertical. */
    private static final Set<String> NOT_VERTICALS = Set.of("reports", "sql", "templates");

    private final Path folder;
    private final DatabaseSettings database;

    /** Creates the store for the settings' definitions folder. */
    YamlReportDefinitionStore(EngineSettings settings) {
        this.folder = settings.requiredDefinitionsFolder();
        this.database = settings.database();
    }

    /**
     * A report file that was found.
     *
     * @param file     the file
     * @param vertical {@code ""} for a shared report, else the vertical's folder name
     */
    private record Found(Path file, String vertical) {
    }

    @Override
    public ReportDefinition load(String reportId) {
        List<Found> found = find().getOrDefault(reportId, List.of());
        if (found.isEmpty()) {
            throw ReportException.invalid("There is no report " + reportId + ": there is no " + reportId + EXTENSION
                    + " in " + folder + " or in any folder below it");
        }
        if (found.size() > 1) {
            throw ReportException.invalid("The report ID " + reportId + " is used more than once: "
                    + String.join(" and ", found.stream().map(f -> f.file().toString()).toList()));
        }
        Path file = found.get(0).file();
        Report report;
        try {
            // The version first, so that a newer format is reported as such and not as unknown keys.
            JsonNode version = YAML.readTree(file.toFile()).path("formatVersion");
            if (!version.isInt() || version.intValue() != FORMAT_VERSION) {
                throw ReportException.invalid(file + ": formatVersion must be " + FORMAT_VERSION);
            }
            // From the file again, not the tree: values such as 007 must stay as they are written.
            report = YAML.readValue(file.toFile(), Report.class);
        } catch (JacksonException unreadable) {
            String line = unreadable.getLocation() == null ? "" : ", line " + unreadable.getLocation().getLineNr();
            throw ReportException.invalid(file + line + ": " + unreadable.getOriginalMessage());
        }
        return new Reader(file, found.get(0).vertical()).toDefinition(report);
    }

    @Override
    public List<String> reportIds() {
        return List.copyOf(find().keySet());
    }

    /** Finds every report file by ID, at any depth below the definitions folder. */
    private Map<String, List<Found>> find() {
        if (!Files.isDirectory(folder)) {
            throw ReportException.invalid("The definitions folder " + folder + " does not exist");
        }
        Map<String, List<Found>> found = new TreeMap<>();
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attributes) {
                    return !dir.equals(folder) && hidden(dir) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) {
                    String name = file.getFileName().toString();
                    if (attributes.isRegularFile() && name.endsWith(EXTENSION) && !hidden(file)) {
                        found.computeIfAbsent(name.substring(0, name.length() - EXTENSION.length()), id -> new ArrayList<>())
                                .add(new Found(file, vertical(file)));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException unreadable) {
            throw ReportException.invalid("Cannot read the folder " + folder + ": " + unreadable);
        }
        return found;
    }

    /** Tells whether a file or folder is hidden: its name starts with a dot. */
    private static boolean hidden(Path path) {
        return path.getFileName().toString().startsWith(".");
    }

    /** Returns the report's vertical: the folder directly below the definitions folder, or {@code ""} when shared. */
    private String vertical(Path file) {
        Path relative = folder.relativize(file);
        if (relative.getNameCount() == 1) {
            return "";
        }
        String top = relative.getName(0).toString();
        return NOT_VERTICALS.contains(top.toLowerCase(Locale.ROOT)) ? "" : top;
    }

    /** Turns one report file into a definition and collects its problems. */
    private final class Reader {

        private final Path file;
        private final String vertical;
        private final List<String> problems = new ArrayList<>();

        /** Creates a reader for one report file. */
        Reader(Path file, String vertical) {
            this.file = file;
            this.vertical = vertical;
        }

        /** Returns a query's SQL from its {@code query} or {@code sql} key; {@code null} when it has neither. */
        private SqlSource sql(String query, String sql, String what) {
            if (query != null && sql != null) {
                problems.add(what + ": use either query (a SQL file) or sql (the SQL itself), not both");
            }
            if (query != null) {
                return SqlSource.file(resource(query, what + ": query"));
            }
            return sql == null ? null : SqlSource.text(sql);
        }

        /**
         * Turns a file name relative to the report's file into one relative to the definitions folder, which the
         * resource store reads. The file must stay in the vertical's folder, or for a shared report in the
         * definitions folder.
         */
        private String resource(String name, String what) {
            if (name == null) {
                return null;
            }
            String unified = name.replace('\\', '/');
            Path boundary = vertical.isEmpty() ? folder : folder.resolve(vertical);
            Path resolved = null;
            if (!unified.startsWith("/") && !unified.contains(":")) {
                try {
                    resolved = file.getParent().resolve(unified).normalize();
                } catch (InvalidPathException invalid) {
                    resolved = null;
                }
            }
            if (resolved == null || !resolved.startsWith(boundary) || resolved.equals(boundary)) {
                problems.add(what + " '" + name + "' must be a file in " + (vertical.isEmpty() ? "the definitions folder"
                        : "the folder of " + vertical) + ", written relative to " + file.getFileName()
                        + ", such as all7-dwp.sql or ../sql/all7-dwp.sql");
                return name;
            }
            return folder.relativize(resolved).toString().replace('\\', '/');
        }

        /**
         * Turns the file's content into a definition.
         *
         * @param report the file's content
         * @return the definition
         * @throws ReportException with exit code 3, listing every problem
         */
        ReportDefinition toDefinition(Report report) {
            List<ReportDefinition.Parameter> parameters = new ArrayList<>();
            if (report.parameters != null) {
                for (Parameter p : report.parameters) {
                    if (p == null) {
                        problems.add("a parameter is empty");
                        continue;
                    }
                    parameters.add(new ReportDefinition.Parameter(p.name,
                            choose(ParameterType.values(), ParameterType::label, p.type, p.name + ": type", problems),
                            choose(ParameterSource.values(), ParameterSource::label, p.source, p.name + ": source", problems),
                            Boolean.TRUE.equals(p.multiple), Boolean.TRUE.equals(p.sensitive), p.min, p.max,
                            p.allowed == null ? List.of() : p.allowed, p.pattern,
                            Boolean.TRUE.equals(p.required), p.defaultValue, p.value, Boolean.TRUE.equals(p.overridable),
                            p.expression, sql(p.query, p.sql, p.name), p.datasource));
                }
            }
            List<ReportDefinition.Dataset> datasets = new ArrayList<>();
            if (report.datasets != null) {
                for (Map.Entry<String, Dataset> entry : report.datasets.entrySet()) {
                    Dataset d = entry.getValue() == null ? new Dataset(null, null, null, null, null, null, null, null) : entry.getValue();
                    boolean api = d.api != null || d.path != null || d.rows != null || d.dates != null;
                    datasets.add(new ReportDefinition.Dataset(entry.getKey(),
                            sql(d.query, d.sql, "dataset " + entry.getKey()), d.datasource,
                            d.shape == null ? ReportDefinition.Shape.ROWS : choose(ReportDefinition.Shape.values(),
                                    ReportDefinition.Shape::label, d.shape, "dataset " + entry.getKey() + ": shape", problems),
                            api ? new ReportDefinition.ApiCall(d.api, d.path, d.rows, d.dates) : null));
                }
            }
            ReportDefinition.Output output = report.output == null ? null : new ReportDefinition.Output(
                    report.output.type == null ? ReportDefinition.OutputType.EXCEL
                            : choose(ReportDefinition.OutputType.values(), Enum::name, report.output.type, "output.type", problems),
                    resource(report.output.template, "output.template"), report.output.fileName,
                    report.output.maxRows == null ? ReportDefinition.Output.DEFAULT_MAX_ROWS : report.output.maxRows,
                    report.output.whenEmpty == null ? ReportDefinition.WhenEmpty.PRODUCE : choose(ReportDefinition.WhenEmpty.values(),
                            Enum::name, report.output.whenEmpty, "output.whenEmpty", problems),
                    textFormats(report.output.textFormats), csv(report.output.csv));
            if (!problems.isEmpty()) {
                throw ReportException.invalid(file + " has problems", problems);
            }
            return new ReportDefinition(report.reportId, report.owner,
                    report.database == null ? null : report.database.datasource,
                    database.overriddenBy(report.database == null ? DatabaseSettings.NONE : report.database.settings()),
                    List.copyOf(parameters), List.copyOf(datasets), output,
                    report.destination == null ? null
                            : new ReportDefinition.Destination(report.destination.target, report.destination.path,
                            report.destination.folder));
        }

        /** Returns the CSV settings with the defaults filled in; {@code null} when there are none. */
        private ReportDefinition.Csv csv(Csv csv) {
            if (csv == null) {
                return null;
            }
            ReportDefinition.Csv standard = ReportDefinition.Csv.DEFAULT;
            return new ReportDefinition.Csv(
                    csv.delimiter == null ? standard.delimiter() : choose(ReportDefinition.Delimiter.values(),
                            ReportDefinition.Delimiter::label, csv.delimiter, "output.csv.delimiter", problems),
                    csv.encoding == null ? standard.encoding() : choose(ReportDefinition.Encoding.values(),
                            ReportDefinition.Encoding::label, csv.encoding, "output.csv.encoding", problems),
                    csv.bom == null ? standard.bom() : csv.bom,
                    csv.lineEnding == null ? standard.lineEnding() : choose(ReportDefinition.LineEnding.values(),
                            Enum::name, csv.lineEnding, "output.csv.lineEnding", problems),
                    csv.protectFormulas == null ? standard.protectFormulas() : csv.protectFormulas);
        }
    }

    /** Returns the text formats with the defaults filled in. */
    private static ReportDefinition.TextFormats textFormats(TextFormats formats) {
        ReportDefinition.TextFormats standard = ReportDefinition.TextFormats.DEFAULT;
        return formats == null ? standard : new ReportDefinition.TextFormats(
                formats.date == null ? standard.date() : formats.date,
                formats.dateTime == null ? standard.dateTime() : formats.dateTime,
                formats.time == null ? standard.time() : formats.time);
    }

    /** Finds the option whose label is the text; adds a problem and returns {@code null} when none is. */
    private static <T> T choose(T[] options, Function<T, String> label, String text, String what, List<String> problems) {
        for (T option : options) {
            if (label.apply(option).equals(text)) {
                return option;
            }
        }
        problems.add(what + (text == null ? " is missing" : " '" + text + "' is not known") + "; use one of "
                + String.join(", ", Arrays.stream(options).map(label).toList()));
        return null;
    }

    // The shape of the file: the names here are the keys people write.

    /** A report file. */
    record Report(Integer formatVersion, String reportId, String owner, Database database,
                  List<Parameter> parameters, LinkedHashMap<String, Dataset> datasets, Output output,
                  Destination destination) {
    }

    /** The {@code database:} block; each setting left out keeps the environment's setting. */
    record Database(String datasource, Integer connectionTimeoutSeconds, Integer queryTimeoutSeconds, Integer checkTimeoutSeconds,
                    Boolean snapshot) {

        /** Returns the settings the block sets. */
        DatabaseSettings settings() {
            return new DatabaseSettings(seconds(connectionTimeoutSeconds), seconds(queryTimeoutSeconds),
                    seconds(checkTimeoutSeconds), snapshot);
        }

        /** Returns seconds as a duration; {@code null} stays {@code null}. */
        private static Duration seconds(Integer seconds) {
            return seconds == null ? null : Duration.ofSeconds(seconds);
        }
    }

    /** An entry of the {@code parameters:} list. */
    record Parameter(String name, String type, String source, Boolean multiple, Boolean sensitive, BigDecimal min, BigDecimal max,
                     List<String> allowed, String pattern, Boolean required,
                     @JsonProperty("default") String defaultValue, String value, Boolean overridable,
                     String expression, String query, String sql, String datasource) {
    }

    /** An entry of the {@code datasets:} map. */
    record Dataset(String query, String sql, String datasource, String shape, String api, String path, String rows, List<String> dates) {
    }

    /** The {@code output:} block. */
    record Output(String type, String template, String fileName, Integer maxRows, String whenEmpty,
                  TextFormats textFormats, Csv csv) {
    }

    /** The {@code output.csv:} block. */
    record Csv(String delimiter, String encoding, Boolean bom, String lineEnding, Boolean protectFormulas) {
    }

    /** The {@code destination:} block. */
    record Destination(String target, String path, String folder) {
    }

    /** The {@code output.textFormats:} block. */
    record TextFormats(String date, String dateTime, String time) {
    }
}
