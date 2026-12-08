package costestimator.plan;

import costestimator.cost.RelationEstimate;
import costestimator.semantic.BoundQuery.BoundTable;

import java.util.ArrayList;
import java.util.List;

/** Reading one table, with all of its selection conditions applied. */
public final class AccessNode extends PlanNode {

    private final BoundTable table;
    private final String method;
    private final String formula;
    private final List<String> conditions;
    private final List<String> appliedOnTheFly;
    private final boolean preservesFileOrder;

    public AccessNode(BoundTable table, String method, String formula, List<String> conditions,
                      List<String> appliedOnTheFly, boolean preservesFileOrder,
                      RelationEstimate estimate, long cost, List<Alternative> alternatives) {
        super(estimate, cost, alternatives);
        this.table = table;
        this.method = method;
        this.formula = formula;
        this.conditions = List.copyOf(conditions);
        this.appliedOnTheFly = List.copyOf(appliedOnTheFly);
        this.preservesFileOrder = preservesFileOrder;
    }

    public BoundTable table() {
        return table;
    }

    public String method() {
        return method;
    }

    public String formula() {
        return formula;
    }

    public List<String> conditions() {
        return conditions;
    }

    public boolean hasConditions() {
        return !conditions.isEmpty();
    }

    public boolean preservesFileOrder() {
        return preservesFileOrder;
    }

    @Override
    public String title() {
        return method + " on " + table.describe();
    }

    @Override
    public List<String> details() {
        List<String> lines = new ArrayList<>();
        if (!conditions.isEmpty()) {
            lines.add("condition: " + String.join(" AND ", conditions));
        }
        if (!appliedOnTheFly.isEmpty() && appliedOnTheFly.size() < conditions.size()) {
            lines.add("checked on each record read: " + String.join(" AND ", appliedOnTheFly));
        }
        lines.add("cost: " + formula);
        return lines;
    }

    @Override
    public List<PlanNode> children() {
        return List.of();
    }
}
