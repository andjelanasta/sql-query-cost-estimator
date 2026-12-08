package costestimator.plan;

import costestimator.cost.RelationEstimate;

import java.util.ArrayList;
import java.util.List;

/** A join of an outer input (any plan) with an inner input (always a single table). */
public final class JoinNode extends PlanNode {

    private final String algorithm;
    private final List<String> conditions;
    private final String formula;
    private final PlanNode outer;
    private final AccessNode inner;

    public JoinNode(String algorithm, List<String> conditions, String formula, PlanNode outer, AccessNode inner,
                    RelationEstimate estimate, long cost, List<Alternative> alternatives) {
        super(estimate, cost, alternatives);
        this.algorithm = algorithm;
        this.conditions = List.copyOf(conditions);
        this.formula = formula;
        this.outer = outer;
        this.inner = inner;
    }

    public String algorithm() {
        return algorithm;
    }

    public PlanNode outer() {
        return outer;
    }

    public AccessNode inner() {
        return inner;
    }

    /**
     * Everything except producing the outer input: depending on the algorithm the inner table may be
     * read once, many times, or only through index lookups, so its reads are counted here.
     */
    @Override
    public long ownCost() {
        return totalCost() - outer.totalCost();
    }

    @Override
    public String title() {
        return algorithm;
    }

    @Override
    public List<String> details() {
        List<String> lines = new ArrayList<>();
        lines.add("condition: " + (conditions.isEmpty() ? "none (Cartesian product)" : String.join(" AND ", conditions)));
        lines.add("cost: " + formula);
        return lines;
    }

    @Override
    public List<PlanNode> children() {
        return List.of(outer, inner);
    }
}
