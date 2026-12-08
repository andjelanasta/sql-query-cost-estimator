package costestimator.plan;

import java.util.List;

/** The SELECT list. Projection is done on the fly while records stream through, so it costs nothing. */
public final class ProjectNode extends PlanNode {

    private final List<String> columns;
    private final PlanNode input;

    public ProjectNode(List<String> columns, PlanNode input) {
        super(input.estimate(), input.totalCost(), List.of());
        this.columns = List.copyOf(columns);
        this.input = input;
    }

    @Override
    public String title() {
        return "Project";
    }

    @Override
    public List<String> details() {
        String list = columns.size() > 8
                ? String.join(", ", columns.subList(0, 8)) + ", … (" + columns.size() + " columns)"
                : String.join(", ", columns);
        return List.of("columns: " + list, "cost: 0 (done on the fly)");
    }

    @Override
    public List<PlanNode> children() {
        return List.of(input);
    }
}
