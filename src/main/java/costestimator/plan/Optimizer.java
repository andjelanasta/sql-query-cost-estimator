package costestimator.plan;

import costestimator.catalog.Catalog;
import costestimator.cost.CostModel;
import costestimator.cost.Formula;
import costestimator.semantic.BoundQuery;
import costestimator.semantic.BoundQuery.BoundTable;
import costestimator.semantic.BoundQuery.ColumnFilter;
import costestimator.semantic.BoundQuery.Filter;
import costestimator.semantic.BoundQuery.JoinPredicate;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the cheapest evaluation plan for a query.
 * <ol>
 *   <li>Selections are pushed down: each table is read with its own conditions applied,
 *       using the cheapest access path ({@link SelectionPlanner}).</li>
 *   <li>Join order: every left-deep order is tried (up to {@value #EXHAUSTIVE_LIMIT} tables);
 *       orders that would need a Cartesian product are skipped when a connected order exists.
 *       For larger queries a greedy strategy is used.</li>
 *   <li>Each join step picks the cheapest algorithm ({@link JoinPlanner}).</li>
 *   <li>ORDER BY adds an external sort, unless the result is already sorted.</li>
 * </ol>
 */
public final class Optimizer {

    public static final int EXHAUSTIVE_LIMIT = 8;

    /** Cost of one join order, for the report. */
    public record JoinOrder(List<String> aliases, long cost) {
        public String describe() {
            return String.join(" ⋈ ", aliases);
        }
    }

    /** The chosen plan and what was compared to find it. */
    public record Result(PlanNode plan, List<JoinOrder> joinOrders, boolean exhaustive, int bufferBlocks) {
    }

    private final Catalog catalog;

    public Optimizer(Catalog catalog) {
        this.catalog = catalog;
    }

    public Result optimize(BoundQuery query) {
        int m = catalog.bufferBlocks();

        // 1. access path for every table, with its own selections
        Map<String, AccessNode> access = new LinkedHashMap<>();
        for (BoundTable t : query.tables()) {
            List<Filter> filters = new ArrayList<>();
            for (Filter f : query.filters()) {
                if (f.column().alias().equals(t.alias())) {
                    filters.add(f);
                }
            }
            List<ColumnFilter> columnFilters = new ArrayList<>();
            for (ColumnFilter cf : query.columnFilters()) {
                if (cf.left().alias().equals(t.alias())) {
                    columnFilters.add(cf);
                }
            }
            access.put(t.alias(), SelectionPlanner.plan(t, filters, columnFilters));
        }

        // 2. join order
        PlanNode best;
        List<JoinOrder> orders = new ArrayList<>();
        boolean exhaustive = true;
        List<String> aliases = new ArrayList<>(access.keySet());

        if (aliases.size() == 1) {
            best = access.get(aliases.get(0));
        } else if (aliases.size() <= EXHAUSTIVE_LIMIT) {
            List<List<String>> permutations = new ArrayList<>();
            permute(aliases, new ArrayList<>(), new boolean[aliases.size()], permutations);
            List<List<String>> connected = new ArrayList<>();
            for (List<String> order : permutations) {
                if (isConnected(order, query.joinPredicates())) {
                    connected.add(order);
                }
            }
            List<List<String>> toTry = connected.isEmpty() ? permutations : connected;
            best = null;
            for (List<String> order : toTry) {
                PlanNode plan = buildLeftDeep(order, access, query.joinPredicates(), m);
                orders.add(new JoinOrder(order, plan.totalCost()));
                if (best == null || plan.totalCost() < best.totalCost()) {
                    best = plan;
                }
            }
        } else {
            exhaustive = false;
            best = greedy(aliases, access, query.joinPredicates(), m, orders);
        }
        orders.sort(Comparator.comparingLong(JoinOrder::cost));

        // 3. ORDER BY
        if (query.orderBy() != null) {
            String column = query.orderBy().qualified();
            Formula sort = best.estimate().isSortedOn(column)
                    ? new Formula(0, "input is already sorted on " + column)
                    : CostModel.externalSort(best.estimate().blocks(), m);
            best = new SortNode(column, query.orderDescending(), sort.explanation(), best,
                    sortedEstimate(best, column), best.totalCost() + sort.cost());
        }

        // 4. SELECT list
        PlanNode root = new ProjectNode(query.outputColumns(), best);
        return new Result(root, orders, exhaustive, m);
    }

    private static costestimator.cost.RelationEstimate sortedEstimate(PlanNode input, String column) {
        var e = input.estimate();
        return new costestimator.cost.RelationEstimate(e.records(), e.recordsPerBlock(), e.distinctValues(),
                Set.of(column));
    }

    private static PlanNode buildLeftDeep(List<String> order, Map<String, AccessNode> access,
                                          List<JoinPredicate> predicates, int m) {
        PlanNode current = access.get(order.get(0));
        Set<String> joined = new HashSet<>();
        joined.add(order.get(0));
        for (int i = 1; i < order.size(); i++) {
            String next = order.get(i);
            current = JoinPlanner.join(current, access.get(next), predicatesBetween(joined, next, predicates), m);
            joined.add(next);
        }
        return current;
    }

    private static PlanNode greedy(List<String> aliases, Map<String, AccessNode> access,
                                   List<JoinPredicate> predicates, int m, List<JoinOrder> orders) {
        PlanNode best = null;
        for (String start : aliases) {
            PlanNode current = access.get(start);
            List<String> order = new ArrayList<>(List.of(start));
            Set<String> joined = new HashSet<>(order);
            while (joined.size() < aliases.size()) {
                JoinNode cheapest = null;
                String chosen = null;
                boolean anyConnected = aliases.stream().anyMatch(a -> !joined.contains(a)
                        && !predicatesBetween(joined, a, predicates).isEmpty());
                for (String candidate : aliases) {
                    if (joined.contains(candidate)) {
                        continue;
                    }
                    List<JoinPredicate> preds = predicatesBetween(joined, candidate, predicates);
                    if (anyConnected && preds.isEmpty()) {
                        continue;
                    }
                    JoinNode node = JoinPlanner.join(current, access.get(candidate), preds, m);
                    if (cheapest == null || node.totalCost() < cheapest.totalCost()) {
                        cheapest = node;
                        chosen = candidate;
                    }
                }
                current = cheapest;
                joined.add(chosen);
                order.add(chosen);
            }
            orders.add(new JoinOrder(order, current.totalCost()));
            if (best == null || current.totalCost() < best.totalCost()) {
                best = current;
            }
        }
        return best;
    }

    /** Join conditions that connect {@code next} with the tables already joined. */
    private static List<JoinPredicate> predicatesBetween(Set<String> joined, String next, List<JoinPredicate> all) {
        List<JoinPredicate> result = new ArrayList<>();
        for (JoinPredicate p : all) {
            String a = p.left().alias();
            String b = p.right().alias();
            if ((a.equals(next) && joined.contains(b)) || (b.equals(next) && joined.contains(a))) {
                result.add(p);
            }
        }
        return result;
    }

    private static boolean isConnected(List<String> order, List<JoinPredicate> predicates) {
        Set<String> joined = new HashSet<>();
        joined.add(order.get(0));
        for (int i = 1; i < order.size(); i++) {
            if (predicatesBetween(joined, order.get(i), predicates).isEmpty()) {
                return false;
            }
            joined.add(order.get(i));
        }
        return true;
    }

    private static void permute(List<String> items, List<String> current, boolean[] used, List<List<String>> out) {
        if (current.size() == items.size()) {
            out.add(new ArrayList<>(current));
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            if (!used[i]) {
                used[i] = true;
                current.add(items.get(i));
                permute(items, current, used, out);
                current.remove(current.size() - 1);
                used[i] = false;
            }
        }
    }
}
