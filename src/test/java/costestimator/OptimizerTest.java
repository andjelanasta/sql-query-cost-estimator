package costestimator;

import costestimator.catalog.Catalog;
import costestimator.catalog.CatalogLoader;
import costestimator.plan.AccessNode;
import costestimator.plan.JoinNode;
import costestimator.plan.Optimizer;
import costestimator.plan.PlanNode;
import costestimator.semantic.SemanticAnalyzer;
import costestimator.sql.Parser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End-to-end checks against examples/university.json. */
class OptimizerTest {

    private final Catalog catalog;

    OptimizerTest() throws IOException {
        catalog = CatalogLoader.load(Path.of("examples", "university.json"));
    }

    /** The plan below the Project node. */
    private PlanNode plan(String sql) {
        var bound = new SemanticAnalyzer(catalog).analyze(Parser.parse(sql));
        return new Optimizer(catalog).optimize(bound).plan().children().get(0);
    }

    @Test
    void keyLookupUsesThePrimaryIndex() {
        PlanNode p = plan("SELECT * FROM student WHERE id = 1234");
        AccessNode access = assertInstanceOf(AccessNode.class, p);
        assertTrue(access.method().startsWith("Primary B+ tree"));
        assertEquals(4, p.totalCost()); // h + 1
    }

    @Test
    void unselectiveSecondaryIndexLosesToLinearScan() {
        PlanNode p = plan("SELECT * FROM student WHERE year >= 3");
        assertEquals("Linear scan", ((AccessNode) p).method());
        assertEquals(1000, p.totalCost());
    }

    @Test
    void rangeOnTheSortOrderReadsOnlyThePrefix() {
        PlanNode p = plan("SELECT * FROM student WHERE id < 100");
        assertEquals("Sorted file scan", ((AccessNode) p).method());
        assertEquals(10, p.totalCost());
    }

    @Test
    void mergeJoinUsesTheExistingSortOrder() {
        PlanNode p = plan("SELECT * FROM student s JOIN enrollment e ON s.id = e.student_id WHERE e.grade = 10");
        JoinNode join = assertInstanceOf(JoinNode.class, p);
        assertEquals("Merge join", join.algorithm());
        // read student (1000) + read enrollment (2500) + sort the 500 filtered blocks (2000)
        assertEquals(5500, p.totalCost());
    }

    @Test
    void joinSizeUsesDistinctValues() {
        PlanNode p = plan("SELECT * FROM student s JOIN enrollment e ON s.id = e.student_id");
        // 10 000 · 50 000 / max(10 000, 10 000)
        assertEquals(50000, p.estimate().records());
    }

    @Test
    void smallInnerTableIsKeptInMemory() {
        PlanNode p = plan("SELECT * FROM course c JOIN department d ON c.dept_id = d.id");
        JoinNode join = assertInstanceOf(JoinNode.class, p);
        assertEquals(42, p.totalCost()); // 40 + 2
        assertTrue(join.algorithm().contains("nested-loop") || join.algorithm().equals("Hash join"));
    }

    @Test
    void orderByOnTheSortedColumnIsFree() {
        PlanNode p = plan("SELECT * FROM course ORDER BY id");
        assertEquals(40, p.totalCost());
    }

    @Test
    void bestJoinOrderIsNotWorseThanAnyOther() {
        var bound = new SemanticAnalyzer(catalog).analyze(Parser.parse(
                "SELECT * FROM student s, enrollment e, course c "
                        + "WHERE s.id = e.student_id AND e.course_id = c.id AND c.credits = 8"));
        Optimizer.Result result = new Optimizer(catalog).optimize(bound);
        long best = result.plan().totalCost();
        for (Optimizer.JoinOrder order : result.joinOrders()) {
            assertTrue(best <= order.cost());
        }
        assertEquals(4, result.joinOrders().size()); // orders that need a Cartesian product are skipped
    }
}
