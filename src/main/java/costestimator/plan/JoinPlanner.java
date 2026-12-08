package costestimator.plan;

import costestimator.catalog.IndexInfo;
import costestimator.catalog.TableStats;
import costestimator.cost.CostModel;
import costestimator.cost.Formula;
import costestimator.cost.RelationEstimate;
import costestimator.cost.Selectivity;
import costestimator.plan.PlanNode.Alternative;
import costestimator.semantic.BoundQuery.BoundColumn;
import costestimator.semantic.BoundQuery.BoundTable;
import costestimator.semantic.BoundQuery.JoinPredicate;
import costestimator.sql.Ast.CompOp;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Joins an outer input (an arbitrary sub-plan, pipelined) with one more table (the inner input)
 * and picks the cheapest of:
 * <ul>
 *   <li>nested-loop join,</li>
 *   <li>block nested-loop join,</li>
 *   <li>indexed nested-loop join (index on the inner join column),</li>
 *   <li>merge join (sorting inputs that are not already sorted),</li>
 *   <li>hash join.</li>
 * </ul>
 * Merge, hash and indexed joins need an equality condition; nested loops work for any condition.
 */
public final class JoinPlanner {

    private JoinPlanner() {
    }

    private record Candidate(String name, Formula formula, AccessNode inner, Set<String> sortedOn) {
    }

    public static JoinNode join(PlanNode outer, AccessNode innerAccess, List<JoinPredicate> predicates, int m) {
        BoundTable innerTable = innerAccess.table();
        String innerAlias = innerTable.alias();
        TableStats innerStats = innerTable.stats();
        RelationEstimate r = outer.estimate();
        RelationEstimate s = innerAccess.estimate();
        long outerCost = outer.totalCost();
        long innerCost = innerAccess.totalCost();

        List<JoinPredicate> equi = new ArrayList<>();
        for (JoinPredicate p : predicates) {
            if (p.isEquiJoin()) {
                equi.add(p);
            }
        }

        RelationEstimate output = estimateJoin(r, s, predicates, innerAlias);
        List<Candidate> candidates = new ArrayList<>();
        int loopBuffer = m - 2; // one block for the inner input, one for the output

        // ---------- nested-loop and block nested-loop ----------
        if (s.blocks() <= loopBuffer) {
            long cost = outerCost + innerCost;
            String why = "inner input fits in memory (b_s = " + s.blocks() + " ≤ M − 2 = " + loopBuffer
                    + "), read once: cost(outer) + cost(inner) = " + outerCost + " + " + innerCost + " = " + cost;
            Set<String> order = new LinkedHashSet<>(r.sortedOn());
            candidates.add(new Candidate("Block nested-loop join", new Formula(cost, why), innerAccess, order));
            candidates.add(new Candidate("Nested-loop join", new Formula(cost, why), innerAccess, order));
        } else {
            // Option 1: scan the stored table again on every pass and check its conditions on the fly.
            AccessNode rescan = rescanNode(innerAccess);
            long bs = innerStats.blocks();
            long nlRescan = outerCost + r.records() * bs;
            long passes = CostModel.ceilDiv(r.blocks(), loopBuffer);
            long bnlRescan = outerCost + passes * bs;
            String nlRescanText = "cost(outer) + n_r · b_s = " + outerCost + " + " + r.records() + " · " + bs
                    + " = " + nlRescan;
            String bnlRescanText = "cost(outer) + ⌈b_r / (M − 2)⌉ · b_s = " + outerCost + " + ⌈" + r.blocks()
                    + " / " + loopBuffer + "⌉ · " + bs + " = " + outerCost + " + " + passes + " · " + bs
                    + " = " + bnlRescan;

            Candidate nl = new Candidate("Nested-loop join", new Formula(nlRescan, nlRescanText), rescan, r.sortedOn());
            Candidate bnl = new Candidate("Block nested-loop join", new Formula(bnlRescan, bnlRescanText), rescan, Set.of());

            // Option 2: apply the inner selection once, write the (smaller) result, and loop over that.
            if (innerAccess.hasConditions() && s.blocks() < bs) {
                long write = s.blocks();
                long base = outerCost + innerCost + write;
                long nlMat = base + r.records() * s.blocks();
                long bnlMat = base + passes * s.blocks();
                if (nlMat < nlRescan) {
                    nl = new Candidate("Nested-loop join (inner selection materialised)", new Formula(nlMat,
                            "cost(outer) + cost(inner) + b_s' (write) + n_r · b_s' = " + outerCost + " + " + innerCost
                                    + " + " + write + " + " + r.records() + " · " + s.blocks() + " = " + nlMat),
                            innerAccess, r.sortedOn());
                }
                if (bnlMat < bnlRescan) {
                    bnl = new Candidate("Block nested-loop join (inner selection materialised)", new Formula(bnlMat,
                            "cost(outer) + cost(inner) + b_s' (write) + ⌈b_r / (M − 2)⌉ · b_s' = " + outerCost + " + "
                                    + innerCost + " + " + write + " + " + passes + " · " + s.blocks() + " = " + bnlMat),
                            innerAccess, Set.of());
                }
            }
            candidates.add(nl);
            candidates.add(bnl);
        }

        // ---------- indexed nested-loop ----------
        for (JoinPredicate p : equi) {
            BoundColumn innerColumn = p.sideOf(innerAlias);
            String column = innerColumn.column().name();
            for (IndexInfo index : innerStats.indexes()) {
                if (!index.column().equals(column)) {
                    continue;
                }
                boolean key = innerStats.isKey(column);
                long matches = Selectivity.matching(innerStats.records(), 1.0 / Math.max(1, innerColumn.column().distinct()));
                Formula lookup = CostModel.indexLookup(index, matches, innerStats.recordsPerBlock(), key);
                long cost = outerCost + r.records() * lookup.cost();
                String text = "cost(outer) + n_r · c = " + outerCost + " + " + r.records() + " · " + lookup.cost()
                        + " = " + cost + ", where c = " + lookup.explanation();
                AccessNode probe = new AccessNode(innerTable, "Index lookup (" + index.describe() + ")",
                        "c = " + lookup.explanation() + " per outer record",
                        innerAccess.conditions(), innerAccess.conditions(), false, s, lookup.cost(), List.of());
                candidates.add(new Candidate("Indexed nested-loop join (" + index.describe() + ")",
                        new Formula(cost, text), probe, r.sortedOn()));
            }
        }

        // ---------- merge join ----------
        for (JoinPredicate p : equi) {
            String outerCol = p.otherSide(innerAlias).qualified();
            String innerCol = p.sideOf(innerAlias).qualified();
            Formula sortR = r.isSortedOn(outerCol)
                    ? new Formula(0, "already sorted on " + outerCol)
                    : CostModel.externalSort(r.blocks(), m);
            Formula sortS = s.isSortedOn(innerCol)
                    ? new Formula(0, "already sorted on " + innerCol)
                    : CostModel.externalSort(s.blocks(), m);
            long cost = outerCost + innerCost + sortR.cost() + sortS.cost();
            String text = "cost(outer) + cost(inner) + sort(outer) + sort(inner) = " + outerCost + " + " + innerCost
                    + " + " + sortR.cost() + " + " + sortS.cost() + " = " + cost
                    + "; sort(outer): " + sortR.explanation() + "; sort(inner): " + sortS.explanation();
            Set<String> order = new LinkedHashSet<>(List.of(outerCol, innerCol));
            candidates.add(new Candidate("Merge join on " + p, new Formula(cost, text), innerAccess, order));
        }

        // ---------- hash join ----------
        if (!equi.isEmpty()) {
            long build = Math.min(r.blocks(), s.blocks());
            boolean innerIsBuild = s.blocks() <= r.blocks();
            long cost;
            String text;
            Set<String> order = Set.of();
            if (build <= loopBuffer) {
                cost = outerCost + innerCost;
                text = "build input fits in memory (b = " + build + " ≤ M − 2 = " + loopBuffer
                        + "): cost(outer) + cost(inner) = " + outerCost + " + " + innerCost + " = " + cost;
                if (innerIsBuild) {
                    order = r.sortedOn(); // the outer input is streamed through once, in order
                }
            } else {
                long passes = CostModel.hashJoinPasses(build, m);
                long extra = 2 * (r.blocks() + s.blocks()) * passes;
                cost = outerCost + innerCost + extra;
                text = "cost(outer) + cost(inner) + 2 · (b_r + b_s) · ⌈log_{M−1}(b_build) − 1⌉ = " + outerCost + " + "
                        + innerCost + " + 2 · (" + r.blocks() + " + " + s.blocks() + ") · " + passes + " = " + cost
                        + (passes > 1 ? "  (recursive partitioning)" : "");
            }
            candidates.add(new Candidate("Hash join", new Formula(cost, text), innerAccess, order));
        }

        Candidate best = candidates.stream().min(Comparator.comparingLong(c -> c.formula().cost())).orElseThrow();

        List<Alternative> alternatives = new ArrayList<>();
        for (Candidate c : candidates) {
            alternatives.add(new Alternative(c.name(), c.formula().cost(), c.formula().explanation(), c == best));
        }
        List<String> conditions = new ArrayList<>();
        for (JoinPredicate p : predicates) {
            conditions.add(p.toString());
        }
        RelationEstimate result = new RelationEstimate(output.records(), output.recordsPerBlock(),
                output.distinctValues(), best.sortedOn());
        String algorithm = best.name().startsWith("Merge join") ? "Merge join" : best.name();
        return new JoinNode(algorithm, conditions, best.formula().explanation(), outer, best.inner(), result,
                best.formula().cost(), alternatives);
    }

    /** The inner table read in full on every pass, with its conditions checked on each record. */
    private static AccessNode rescanNode(AccessNode access) {
        long b = access.table().stats().blocks();
        return new AccessNode(access.table(), "Linear scan (repeated for each pass)", "b = " + b + " per pass",
                access.conditions(), access.conditions(), true, access.estimate(), b, List.of());
    }

    /**
     * Size of r ⋈ s: n_r · n_s / max(V(A, r), V(B, s)) for each equality condition;
     * 1/2 for a range condition; 1 − 1/max(V) for {@code <>}.
     */
    static RelationEstimate estimateJoin(RelationEstimate r, RelationEstimate s, List<JoinPredicate> predicates,
                                         String innerAlias) {
        double size = (double) r.records() * s.records();
        Map<String, Long> distinct = new LinkedHashMap<>();
        distinct.putAll(r.distinctValues());
        distinct.putAll(s.distinctValues());
        for (JoinPredicate p : predicates) {
            String outerCol = p.otherSide(innerAlias).qualified();
            String innerCol = p.sideOf(innerAlias).qualified();
            long vr = r.distinct(outerCol);
            long vs = s.distinct(innerCol);
            if (p.op() == CompOp.EQ) {
                size /= Math.max(vr, vs);
                long common = Math.min(vr, vs);
                distinct.put(outerCol, common);
                distinct.put(innerCol, common);
            } else {
                size *= Selectivity.ofColumns(p.op(), vr, vs);
            }
        }
        long records = (r.records() == 0 || s.records() == 0) ? 0 : Math.max(1, (long) Math.ceil(size - 1e-9));
        long fr = r.recordsPerBlock();
        long fs = s.recordsPerBlock();
        long f = Math.max(1, (fr * fs) / (fr + fs)); // a joined record is as wide as both inputs together
        return new RelationEstimate(records, f, distinct, Set.of());
    }
}
