package com.tx.report.definition;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.MatchResult;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a report's SQL to catch mistakes early. What really protects a database is that the engine's login may only
 * read.
 */
public final class SqlText {

    /** Comments, 'text', "names" and [names], whose content is not SQL code. */
    private static final Pattern NOT_CODE = Pattern.compile(
            "--[^\\r\\n]*+|/\\*.*?\\*/|'[^']*+'|\"[^\"]*+\"|\\[[^\\]]*+\\]", Pattern.DOTALL);
    private static final Pattern PARAMETER = Pattern.compile("(?<![:\\w]):([A-Za-z_]\\w*)");
    private static final Pattern QUERY = Pattern.compile("(SELECT|WITH)\\b.*", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern CHANGES_DATA = Pattern.compile(
            "\\b(INSERT|UPDATE|DELETE|MERGE|INTO|CREATE|ALTER|DROP|TRUNCATE|EXEC|EXECUTE|GRANT|REVOKE|DENY)\\b",
            Pattern.CASE_INSENSITIVE);

    private final String code;

    /**
     * Prepares a query for checking.
     *
     * @param sql the query's text
     */
    public SqlText(String sql) {
        this.code = NOT_CODE.matcher(sql).replaceAll(" ").strip();
    }

    /**
     * Finds the parameters the query uses.
     *
     * @return the names written as {@code :NAME}, outside comments and quotes
     */
    public Set<String> parameters() {
        Set<String> names = new LinkedHashSet<>();
        Matcher matcher = PARAMETER.matcher(code);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }

    /**
     * Tells whether SQL on a single line has a {@code --} comment with text in it. YAML's {@code >} joins lines, and
     * the comment then hides the lines that came after it, such as a {@code WHERE}.
     */
    static boolean isCutByComment(String sql) {
        String line = sql.strip();
        return line.lines().count() == 1
                && NOT_CODE.matcher(line).results().map(MatchResult::group).anyMatch(part -> part.startsWith("--") && part.length() > 2);
    }

    /** Returns why the SQL is not a single read-only SELECT query, or empty when it is one. */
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
