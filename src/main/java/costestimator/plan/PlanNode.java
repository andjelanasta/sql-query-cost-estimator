package costestimator.plan;

import costestimator.cost.RelationEstimate;

import java.util.List;

/**
 * One operator of a query evaluation plan.
 * <p>
 * {@link #totalCost()} is cumulative: the cost of this operator plus everything below it.
 */
public abstract class PlanNode {

    /** An option the optimizer considered for this operator. */
    public record Alternative(String name, long cost, String formula, boolean chosen) {
    }

    private final RelationEstimate estimate;
    private final long totalCost;
    private final List<Alternative> alternatives;

    protected PlanNode(RelationEstimate estimate, long totalCost, List<Alternative> alternatives) {
        this.estimate = estimate;
        this.totalCost = totalCost;
        this.alternatives = List.copyOf(alternatives);
    }

    /** Estimated size of this operator's output. */
    public RelationEstimate estimate() {
        return estimate;
    }

    /** Cost of this operator including all of its inputs. */
    public long totalCost() {
        return totalCost;
    }

    /** Cost added by this operator alone. */
    public long ownCost() {
        long inputs = 0;
        for (PlanNode child : children()) {
            inputs += child.totalCost();
        }
        return totalCost - inputs;
    }

    public List<Alternative> alternatives() {
        return alternatives;
    }

    /** Short name of the operator, e.g. "Hash join". */
    public abstract String title();

    /** Extra lines shown under the title: conditions, chosen formula, etc. */
    public abstract List<String> details();

    public abstract List<PlanNode> children();
}
