package com.tx.report.definition;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks on a report's SQL. They catch mistakes early; what really protects a database is that the
 * engine's login may only read.
 */
public final class SqlText {

    /** Comments, 'text', "names" and [names]: nothing in them is SQL code. */
    private static final Pattern NOT_CODE = Pattern.compile(
            "--[^\\r\\n]*+|/\\*.*?\\*/|'[^']*+'|\"[^\"]*+\"|\\[[^\\]]*+\\]", Pattern.DOTALL);
    private static final Pattern PARAMETER = Pattern.compile("(?<![:\\w]):([A-Za-z_]\\w*)");
    private static final Pattern QUERY = Pattern.compile("(SELECT|WITH)\\b.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHANGES_DATA = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|MERGE|INTO|CREATE|ALTER|DROP|TRUNCATE|EXEC|EXECUTE|GRANT|REVOKE|DENY)\\b",
            Pattern.CASE_INSENSITIVE);

    private final String code;

    public SqlText(String sql) {
        this.code = NOT_CODE.matcher(sql).replaceAll(" ").strip();
    }

    /** The names written as {@code :NAME}. */
    public Set<String> parameters() {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PARAMETER.matcher(code);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    /** Why this is not one SELECT statement, if it is not. */
    Optional<String> problem() {
        if (!QUERY.matcher(code).matches()) {
            return Optional.of("must be a SELECT query");
        }
        int end = code.indexOf(';');
        if (end >= 0 && !code.substring(end + 1).isBlank()) {
            return Optional.of("must be a single query");
        }
        Matcher change = CHANGES_DATA.matcher(code);
        return change.find()
                ? Optional.of("must only read data, but contains " + change.group().toUpperCase(Locale.ROOT))
                : Optional.empty();
    }
}
