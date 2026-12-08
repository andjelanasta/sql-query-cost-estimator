package costestimator.plan;

import costestimator.catalog.ColumnStats;
import costestimator.catalog.IndexInfo;
import costestimator.catalog.TableStats;
import costestimator.cost.CostModel;
import costestimator.cost.Formula;
import costestimator.cost.RelationEstimate;
import costestimator.cost.Selectivity;
import costestimator.plan.PlanNode.Alternative;
import costestimator.semantic.BoundQuery.BoundTable;
import costestimator.semantic.BoundQuery.ColumnFilter;
import costestimator.semantic.BoundQuery.Filter;
import costestimator.sql.Ast.CompOp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Chooses how to read one table with its selection conditions.
 * <p>
 * Every applicable access path is costed:
 * <ul>
 *   <li>A1 linear scan (always possible),</li>
 *   <li>A2 binary search when the file is sorted on the attribute,</li>
 *   <li>A3–A6 B+ tree index (primary or secondary, equality or range),</li>
 *   <li>hash index (equality only).</li>
 * </ul>
 * A path uses one condition; the remaining conditions are checked on each record that is read
 * (Silberschatz A7, conjunctive selection using one index).
 */
public final class SelectionPlanner {

    private SelectionPlanner() {
    }

    private record Candidate(String name, Formula formula, boolean preservesOrder, Filter used) {
    }

    public static AccessNode plan(BoundTable table, List<Filter> filters, List<ColumnFilter> columnFilters) {
        TableStats stats = table.stats();
        String alias = table.alias();
        long n = stats.records();
        long b = stats.blocks();
        long f = stats.recordsPerBlock();

        // ---- size estimate ----
        Map<String, Double> selectivityByColumn = new HashMap<>();
        Set<String> equalityColumns = new LinkedHashSet<>();
        double selectivity = 1.0;
        for (Filter filter : filters) {
            ColumnStats c = filter.column().column();
            double s = Selectivity.of(filter.op(), filter.value(), c, c.distinct());
            selectivity *= s;
            selectivityByColumn.merge(c.name(), s, (x, y) -> x * y);
            if (filter.op() == CompOp.EQ) {
                equalityColumns.add(c.name());
            }
        }
        for (ColumnFilter cf : columnFilters) {
            selectivity *= Selectivity.ofColumns(cf.op(), cf.left().column().distinct(), cf.right().column().distinct());
        }
        long resultRecords = filters.isEmpty() && columnFilters.isEmpty() ? n : Selectivity.matching(n, selectivity);

        Map<String, Long> distinct = new LinkedHashMap<>();
        for (ColumnStats c : stats.columns().values()) {
            long v = c.distinct();
            if (equalityColumns.contains(c.name())) {
                v = 1;
            } else if (selectivityByColumn.containsKey(c.name())) {
                v = (long) Math.ceil(v * selectivityByColumn.get(c.name()));
            }
            distinct.put(alias + "." + c.name(), v);
        }

        // ---- access paths ----
        List<Candidate> candidates = new ArrayList<>();
        Filter keyEquality = null;
        for (Filter filter : filters) {
            if (filter.op() == CompOp.EQ && stats.isKey(filter.column().column().name())) {
                keyEquality = filter;
                break;
            }
        }
        if (keyEquality != null) {
            candidates.add(new Candidate("Linear scan", CostModel.linearScanKey(b), true, keyEquality));
        } else {
            candidates.add(new Candidate("Linear scan", CostModel.linearScan(b), true, null));
        }

        for (Filter filter : filters) {
            if (filter.op() == CompOp.NE) {
                continue; // <> can only be checked during a scan
            }
            String column = filter.column().column().name();
            boolean key = stats.isKey(column) && filter.op() == CompOp.EQ;
            double s = Selectivity.of(filter.op(), filter.value(), filter.column().column(),
                    filter.column().column().distinct());
            long sc = Selectivity.matching(n, s);
            long matchingBlocks = CostModel.ceilDiv(sc, f);
            boolean prefixRange = filter.op() == CompOp.LT || filter.op() == CompOp.LE;

            if (column.equals(stats.sortedOn())) {
                if (prefixRange) {
                    candidates.add(new Candidate("Sorted file scan using " + filter,
                            CostModel.sortedPrefixScan(matchingBlocks), true, filter));
                } else {
                    candidates.add(new Candidate("Binary search using " + filter,
                            CostModel.binarySearch(b, key ? 1 : matchingBlocks), true, filter));
                }
            }

            for (IndexInfo index : stats.indexes()) {
                if (!index.column().equals(column)) {
                    continue;
                }
                if (index.kind() == IndexInfo.Kind.HASH && filter.op() != CompOp.EQ) {
                    continue; // a hash index cannot answer range queries
                }
                if (index.clustering() && prefixRange) {
                    continue; // covered by the sorted file scan above: the index is not needed
                }
                String name = (index.clustering() ? "Primary " : "Secondary ") + index.kind().label()
                        + " index scan using " + filter;
                candidates.add(new Candidate(name, CostModel.indexLookup(index, sc, f, key),
                        index.clustering(), filter));
            }
        }

        Candidate best = candidates.stream().min(Comparator.comparingLong(c -> c.formula().cost())).orElseThrow();

        // ---- output ----
        List<Alternative> alternatives = new ArrayList<>();
        for (Candidate c : candidates) {
            alternatives.add(new Alternative(c.name(), c.formula().cost(), c.formula().explanation(), c == best));
        }

        List<String> conditions = new ArrayList<>();
        List<String> onTheFly = new ArrayList<>();
        for (Filter filter : filters) {
            conditions.add(filter.toString());
            if (filter != best.used() || best.name().startsWith("Linear scan")) {
                onTheFly.add(filter.toString());
            }
        }
        for (ColumnFilter cf : columnFilters) {
            conditions.add(cf.toString());
            onTheFly.add(cf.toString());
        }

        Set<String> sortedOn = new LinkedHashSet<>();
        if (best.preservesOrder() && stats.sortedOn() != null) {
            sortedOn.add(alias + "." + stats.sortedOn());
        }

        RelationEstimate estimate = conditions.isEmpty()
                ? RelationEstimate.ofTable(n, b, f, distinct, sortedOn)
                : new RelationEstimate(resultRecords, f, distinct, sortedOn);

        String method = best.name().startsWith("Linear scan") ? "Linear scan"
                : best.name().substring(0, best.name().indexOf(" using "));
        return new AccessNode(table, method, best.formula().explanation(), conditions, onTheFly,
                best.preservesOrder(), estimate, best.formula().cost(), alternatives);
    }
}
