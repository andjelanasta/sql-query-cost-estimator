package costestimator;

import costestimator.catalog.Catalog;
import costestimator.catalog.CatalogLoader;
import costestimator.catalog.StatisticsException;
import costestimator.json.JsonException;
import costestimator.plan.Optimizer;
import costestimator.plan.PlanPrinter;
import costestimator.semantic.BoundQuery;
import costestimator.semantic.SemanticAnalyzer;
import costestimator.semantic.SemanticException;
import costestimator.sql.Ast.Query;
import costestimator.sql.Parser;
import costestimator.sql.SqlSyntaxException;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Command-line entry point.
 *
 * <pre>
 * java -jar cost-estimator.jar --stats examples/university.json --query "SELECT * FROM student WHERE id = 5"
 * java -jar cost-estimator.jar --stats examples/university.json --query-file examples/queries.sql --verbose
 * </pre>
 */
public final class Main {

    private static final String USAGE = String.join("\n",
            "Usage:",
            "  java -jar cost-estimator.jar --stats <statistics.json> --query \"<SQL>\" [--verbose]",
            "  java -jar cost-estimator.jar --stats <statistics.json> --query-file <queries.sql> [--verbose]",
            "",
            "Options:",
            "  --stats <file>        JSON file with table statistics, indexes and buffer size",
            "  --query <sql>         a single query",
            "  --query-file <file>   one or more queries separated by ';'",
            "  --verbose             show every access path, join algorithm and join order considered");

    private Main() {
    }

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        int status;
        try {
            status = run(args, out, err);
        } catch (UsageException ex) {
            err.println(ex.getMessage() + "\n\n" + USAGE);
            status = 2;
        }
        System.exit(status);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        String statsFile = null;
        String query = null;
        String queryFile = null;
        boolean verbose = false;

        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--stats":
                    statsFile = value(args, ++i);
                    break;
                case "--query":
                    query = value(args, ++i);
                    break;
                case "--query-file":
                    queryFile = value(args, ++i);
                    break;
                case "--verbose":
                case "-v":
                    verbose = true;
                    break;
                case "--help":
                case "-h":
                    out.println(USAGE);
                    return 0;
                default:
                    err.println("Unknown option: " + args[i] + "\n\n" + USAGE);
                    return 2;
            }
        }
        if (statsFile == null || (query == null) == (queryFile == null)) {
            err.println(USAGE);
            return 2;
        }

        Catalog catalog;
        try {
            catalog = CatalogLoader.load(Path.of(statsFile));
        } catch (IOException ex) {
            err.println("Cannot read statistics file '" + statsFile + "': " + ex.getMessage());
            return 2;
        } catch (JsonException ex) {
            err.println("Statistics file is not valid JSON: " + ex.getMessage());
            return 2;
        } catch (StatisticsException ex) {
            err.println("Invalid statistics: " + ex.getMessage());
            return 2;
        }

        List<String> queries;
        if (queryFile != null) {
            try {
                queries = splitStatements(Files.readString(Path.of(queryFile), StandardCharsets.UTF_8));
            } catch (IOException ex) {
                err.println("Cannot read query file '" + queryFile + "': " + ex.getMessage());
                return 2;
            }
        } else {
            queries = List.of(query);
        }

        int failures = 0;
        for (int i = 0; i < queries.size(); i++) {
            if (queries.size() > 1) {
                out.println("=".repeat(78));
                out.println("Query " + (i + 1) + ": " + oneLine(queries.get(i)));
                out.println("=".repeat(78));
            }
            if (!estimate(queries.get(i), catalog, verbose, out)) {
                failures++;
            }
            if (i < queries.size() - 1) {
                out.println();
            }
        }
        return failures == 0 ? 0 : 1;
    }

    /** Runs the whole pipeline for one query. Returns {@code false} if the query is invalid. */
    static boolean estimate(String sql, Catalog catalog, boolean verbose, PrintStream out) {
        try {
            Query parsed = Parser.parse(sql);
            BoundQuery bound = new SemanticAnalyzer(catalog).analyze(parsed);
            out.println("✔ Query is valid.");
            for (String warning : bound.warnings()) {
                out.println("⚠ " + warning);
            }
            out.println();
            Optimizer.Result result = new Optimizer(catalog).optimize(bound);
            out.print(PlanPrinter.print(result, verbose));
            return true;
        } catch (SqlSyntaxException | SemanticException ex) {
            out.println("✘ " + ex.getMessage());
            return false;
        }
    }

    /** Splits a script on ';' characters that are not inside string literals or comments. */
    static List<String> splitStatements(String script) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inString = false;
        for (int i = 0; i < script.length(); i++) {
            char c = script.charAt(i);
            if (!inString && c == '-' && i + 1 < script.length() && script.charAt(i + 1) == '-') {
                while (i < script.length() && script.charAt(i) != '\n') {
                    i++;
                }
                current.append('\n');
                continue;
            }
            if (c == '\'') {
                inString = !inString;
            }
            if (c == ';' && !inString) {
                addIfNotBlank(result, current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        addIfNotBlank(result, current.toString());
        return result;
    }

    private static void addIfNotBlank(List<String> list, String statement) {
        if (!statement.isBlank()) {
            list.add(statement.strip());
        }
    }

    private static String oneLine(String sql) {
        return sql.replaceAll("\\s+", " ").strip();
    }

    private static String value(String[] args, int index) {
        if (index >= args.length || args[index].startsWith("--")) {
            throw new UsageException("Missing value for " + args[index - 1]);
        }
        return args[index];
    }

    private static final class UsageException extends RuntimeException {
        UsageException(String message) {
            super(message);
        }
    }
}
