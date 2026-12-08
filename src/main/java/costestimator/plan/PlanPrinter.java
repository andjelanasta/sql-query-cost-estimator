package costestimator.plan;

import costestimator.plan.PlanNode.Alternative;

import java.text.NumberFormat;
import java.util.List;
import java.util.Locale;

/** Renders a plan as a text tree, optionally with every alternative that was considered. */
public final class PlanPrinter {

    private static final NumberFormat NUMBERS = NumberFormat.getIntegerInstance(Locale.US);

    private final boolean verbose;
    private final StringBuilder out = new StringBuilder();

    private PlanPrinter(boolean verbose) {
        this.verbose = verbose;
    }

    public static String print(Optimizer.Result result, boolean verbose) {
        PlanPrinter p = new PlanPrinter(verbose);
        p.render(result);
        return p.out.toString();
    }

    public static String number(long value) {
        return NUMBERS.format(value);
    }

    private void render(Optimizer.Result result) {
        PlanNode root = result.plan();
        out.append("Best plan  (M = ").append(result.bufferBlocks()).append(" buffer blocks)\n\n");
        node(root, "", "", false);
        out.append('\n');
        out.append("Estimated result: ").append(number(root.estimate().records())).append(" records in ")
                .append(number(root.estimate().blocks())).append(" blocks\n");
        out.append("ESTIMATED COST:   ").append(number(root.totalCost())).append(" block transfers\n");

        List<Optimizer.JoinOrder> orders = result.joinOrders();
        if (!orders.isEmpty()) {
            out.append('\n');
            out.append("Join orders compared").append(result.exhaustive() ? "" : " (greedy search)").append(": ")
                    .append(orders.size()).append('\n');
            int shown = verbose ? orders.size() : Math.min(5, orders.size());
            for (int i = 0; i < shown; i++) {
                Optimizer.JoinOrder o = orders.get(i);
                out.append(String.format("  %s %-45s %s%n", i == 0 ? "*" : " ", o.describe(), number(o.cost())));
            }
            if (shown < orders.size()) {
                out.append("  … ").append(orders.size() - shown).append(" more (use --verbose to see all)\n");
            }
        }
    }

    private void node(PlanNode node, String prefix, String childPrefix, boolean isInner) {
        out.append(prefix).append(node.title());
        if (!(node instanceof ProjectNode)) {
            out.append("   [≈ ").append(number(node.estimate().records())).append(" rec, ")
                    .append(number(node.estimate().blocks())).append(" blk]");
        }
        out.append('\n');

        List<PlanNode> children = node.children();
        String detailPrefix = childPrefix + (children.isEmpty() ? "    " : "│   ");
        for (String line : node.details()) {
            out.append(detailPrefix).append(line).append('\n');
        }
        if (node instanceof JoinNode) {
            out.append(detailPrefix).append("cost of this join: ").append(number(node.ownCost()))
                    .append(", total so far: ").append(number(node.totalCost())).append('\n');
        } else if (node instanceof AccessNode && isInner) {
            out.append(detailPrefix).append("(inner input: its reads are counted in the join above)\n");
        } else if (node instanceof SortNode) {
            out.append(detailPrefix).append("total so far: ").append(number(node.totalCost())).append('\n');
        }

        if (verbose && node.alternatives().size() > 1) {
            out.append(detailPrefix).append("alternatives considered:\n");
            for (Alternative a : node.alternatives()) {
                out.append(detailPrefix).append(a.chosen() ? "  ✔ " : "    ")
                        .append(String.format("%-60s %s", a.name(), number(a.cost()))).append('\n');
                out.append(detailPrefix).append("        ").append(a.formula()).append('\n');
            }
        }

        for (int i = 0; i < children.size(); i++) {
            boolean last = i == children.size() - 1;
            PlanNode child = children.get(i);
            boolean childIsInner = node instanceof JoinNode && child == ((JoinNode) node).inner();
            String label = node instanceof JoinNode ? (childIsInner ? "inner: " : "outer: ") : "";
            node(child,
                    childPrefix + (last ? "└── " : "├── ") + label,
                    childPrefix + (last ? "    " : "│   "),
                    childIsInner);
        }
    }
}
