package costestimator.semantic;

import costestimator.catalog.Catalog;
import costestimator.catalog.ColumnStats;
import costestimator.catalog.ColumnType;
import costestimator.catalog.TableStats;
import costestimator.semantic.BoundQuery.BoundColumn;
import costestimator.semantic.BoundQuery.BoundTable;
import costestimator.semantic.BoundQuery.ColumnFilter;
import costestimator.semantic.BoundQuery.Filter;
import costestimator.semantic.BoundQuery.JoinPredicate;
import costestimator.sql.Ast.ColumnRef;
import costestimator.sql.Ast.Comparison;
import costestimator.sql.Ast.CompOp;
import costestimator.sql.Ast.Condition;
import costestimator.sql.Ast.Literal;
import costestimator.sql.Ast.Operand;
import costestimator.sql.Ast.Query;
import costestimator.sql.Ast.SelectItem;
import costestimator.sql.Ast.TableRef;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the parsed query against the catalog:
 * <ul>
 *   <li>every table exists and every alias is unique,</li>
 *   <li>every column exists and unqualified names are not ambiguous,</li>
 *   <li>conditions in ON only use tables that are already joined,</li>
 *   <li>compared values have compatible types (no {@code age = 'abc'}).</li>
 * </ul>
 * It then classifies each condition as a filter on one table or as a join predicate.
 */
public final class SemanticAnalyzer {

    private final Catalog catalog;

    public SemanticAnalyzer(Catalog catalog) {
        this.catalog = catalog;
    }

    public BoundQuery analyze(Query query) {
        // 1. FROM: resolve tables and aliases
        List<BoundTable> tables = new ArrayList<>();
        Map<String, BoundTable> byAlias = new LinkedHashMap<>();
        for (TableRef ref : query.from()) {
            TableStats stats = catalog.table(ref.table()).orElseThrow(() ->
                    new SemanticException("Table '" + ref.table() + "' does not exist. Known tables: "
                            + String.join(", ", catalog.tables().keySet())));
            String alias = ref.effectiveAlias();
            if (byAlias.containsKey(alias)) {
                throw new SemanticException("The name '" + alias + "' is used for more than one table in FROM;"
                        + " give each table a unique alias");
            }
            BoundTable bound = new BoundTable(alias, stats);
            byAlias.put(alias, bound);
            tables.add(bound);
        }

        // 2. Conditions
        List<Filter> filters = new ArrayList<>();
        List<ColumnFilter> columnFilters = new ArrayList<>();
        List<JoinPredicate> joins = new ArrayList<>();
        List<String> warnings = new ArrayList<>();

        for (Condition condition : query.conditions()) {
            List<BoundTable> visible = tables.subList(0, Math.min(condition.visibleTables(), tables.size()));
            Comparison cmp = condition.comparison();
            Operand left = cmp.left();
            Operand right = cmp.right();

            if (left instanceof Literal && right instanceof Literal) {
                throw new SemanticException("Condition '" + cmp + "' compares two constants;"
                        + " at least one side must be a column");
            }

            if (left instanceof Literal lit && right instanceof ColumnRef col) {
                // 5 < s.year  is rewritten as  s.year > 5
                BoundColumn column = resolve(col, visible, condition);
                checkLiteral(column, lit, cmp);
                filters.add(new Filter(column, cmp.op().flip(), lit));
                warnIfOutOfRange(column, cmp.op().flip(), lit, warnings);
            } else if (left instanceof ColumnRef col && right instanceof Literal lit) {
                BoundColumn column = resolve(col, visible, condition);
                checkLiteral(column, lit, cmp);
                filters.add(new Filter(column, cmp.op(), lit));
                warnIfOutOfRange(column, cmp.op(), lit, warnings);
            } else {
                BoundColumn a = resolve((ColumnRef) left, visible, condition);
                BoundColumn b = resolve((ColumnRef) right, visible, condition);
                if (a.column().type().isNumeric() != b.column().type().isNumeric()) {
                    throw new SemanticException("Condition '" + cmp + "' compares " + describeType(a)
                            + " with " + describeType(b));
                }
                if (a.alias().equals(b.alias())) {
                    if (a.column().name().equals(b.column().name())) {
                        warnings.add("Condition '" + cmp + "' compares a column with itself");
                    }
                    columnFilters.add(new ColumnFilter(a, cmp.op(), b));
                } else {
                    if (condition.fromOnClause()) {
                        String newest = tables.get(condition.visibleTables() - 1).alias();
                        if (!a.alias().equals(newest) && !b.alias().equals(newest)) {
                            warnings.add("ON condition '" + cmp + "' does not use the table it is attached to ("
                                    + newest + ")");
                        }
                    }
                    joins.add(new JoinPredicate(a, cmp.op(), b));
                }
            }
        }

        // 3. SELECT list
        List<String> output = new ArrayList<>();
        for (SelectItem item : query.select()) {
            if (item.star() && item.starQualifier() == null) {
                for (BoundTable t : tables) {
                    for (ColumnStats c : t.stats().columns().values()) {
                        output.add(t.alias() + "." + c.name());
                    }
                }
            } else if (item.star()) {
                BoundTable t = byAlias.get(item.starQualifier());
                if (t == null) {
                    throw new SemanticException("'" + item.starQualifier() + ".*' refers to a table that is not in FROM");
                }
                for (ColumnStats c : t.stats().columns().values()) {
                    output.add(t.alias() + "." + c.name());
                }
            } else {
                output.add(resolve(item.column(), tables, null).qualified());
            }
        }

        // 4. ORDER BY
        BoundColumn orderBy = null;
        boolean descending = false;
        if (query.orderBy() != null) {
            orderBy = resolve(query.orderBy().column(), tables, null);
            descending = query.orderBy().descending();
        }

        // 5. Cross products are legal, but usually a mistake
        if (tables.size() > 1) {
            for (BoundTable t : tables) {
                boolean connected = joins.stream().anyMatch(j ->
                        j.left().alias().equals(t.alias()) || j.right().alias().equals(t.alias()));
                if (!connected) {
                    warnings.add("Table '" + t.alias() + "' is not connected to the other tables by any join"
                            + " condition, so the query contains a Cartesian product");
                }
            }
        }

        return new BoundQuery(tables, filters, columnFilters, joins, output, orderBy, descending, warnings);
    }

    private BoundColumn resolve(ColumnRef ref, List<BoundTable> visible, Condition condition) {
        if (ref.qualifier() != null) {
            BoundTable table = null;
            for (BoundTable t : visible) {
                if (t.alias().equals(ref.qualifier())) {
                    table = t;
                }
            }
            if (table == null) {
                if (condition != null && condition.fromOnClause()) {
                    throw new SemanticException("'" + ref + "' in an ON condition refers to '" + ref.qualifier()
                            + "', which is not joined yet at that point (or does not exist)");
                }
                throw new SemanticException("'" + ref.qualifier() + "' in '" + ref + "' is not a table or alias in FROM");
            }
            BoundTable t = table;
            ColumnStats column = t.stats().column(ref.column()).orElseThrow(() ->
                    new SemanticException("Table '" + t.stats().name() + "' has no column '" + ref.column() + "'"));
            return new BoundColumn(t.alias(), column);
        }

        List<BoundColumn> matches = new ArrayList<>();
        for (BoundTable t : visible) {
            t.stats().column(ref.column()).ifPresent(c -> matches.add(new BoundColumn(t.alias(), c)));
        }
        if (matches.isEmpty()) {
            throw new SemanticException("Column '" + ref.column() + "' does not exist in "
                    + (visible.size() == 1 ? "table '" + visible.get(0).stats().name() + "'" : "any table in FROM"));
        }
        if (matches.size() > 1) {
            List<String> options = new ArrayList<>();
            for (BoundColumn m : matches) {
                options.add(m.qualified());
            }
            throw new SemanticException("Column '" + ref.column() + "' is ambiguous; write one of: "
                    + String.join(", ", options));
        }
        return matches.get(0);
    }

    private static void checkLiteral(BoundColumn column, Literal literal, Comparison cmp) {
        ColumnType type = column.column().type();
        if (type.isNumeric() && literal.isString()) {
            throw new SemanticException("Condition '" + cmp + "' compares numeric column " + column
                    + " with the text " + literal);
        }
        if (!type.isNumeric() && !literal.isString()) {
            throw new SemanticException("Condition '" + cmp + "' compares text column " + column
                    + " with the number " + literal + "; put the value in quotes");
        }
    }

    private static void warnIfOutOfRange(BoundColumn column, CompOp op, Literal literal, List<String> warnings) {
        ColumnStats c = column.column();
        if (literal.isString() || !c.hasRange()) {
            return;
        }
        double v = literal.asNumber();
        boolean empty = (op == CompOp.EQ && (v < c.min() || v > c.max()))
                || ((op == CompOp.LT) && v <= c.min())
                || ((op == CompOp.LE) && v < c.min())
                || ((op == CompOp.GT) && v >= c.max())
                || ((op == CompOp.GE) && v > c.max());
        if (empty) {
            warnings.add("Condition '" + column + " " + op.symbol() + " " + literal + "' is outside the range ["
                    + format(c.min()) + ", " + format(c.max()) + "] in the statistics; the result is probably empty");
        }
    }

    private static String describeType(BoundColumn c) {
        return (c.column().type().isNumeric() ? "numeric" : "text") + " column " + c;
    }

    private static String format(double d) {
        return d == Math.rint(d) ? Long.toString((long) d) : Double.toString(d);
    }
}
