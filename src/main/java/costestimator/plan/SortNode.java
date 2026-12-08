package costestimator.plan;

import costestimator.cost.RelationEstimate;

import java.util.List;

/** ORDER BY, implemented with external merge sort (or nothing, if the input is already sorted). */
public final class SortNode extends PlanNode {

    private final String column;
    private final boolean descending;
    private final String formula;
    private final PlanNode input;

    public SortNode(String column, boolean descending, String formula, PlanNode input,
                    RelationEstimate estimate, long cost) {
        super(estimate, cost, List.of());
        this.column = column;
        this.descending = descending;
        this.formula = formula;
        this.input = input;
    }

    @Override
    public String title() {
        return "Sort by " + column + (descending ? " DESC" : "");
    }

    @Override
    public List<String> details() {
        return List.of("cost: " + formula);
    }

    @Override
    public List<PlanNode> children() {
        return List.of(input);
    }
}
