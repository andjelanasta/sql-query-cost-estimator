package costestimator;

import costestimator.catalog.Catalog;
import costestimator.catalog.CatalogLoader;
import costestimator.catalog.StatisticsException;
import costestimator.semantic.BoundQuery;
import costestimator.semantic.SemanticAnalyzer;
import costestimator.semantic.SemanticException;
import costestimator.sql.Parser;
import costestimator.sql.SqlSyntaxException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidationTest {

    private static final String STATS = """
            {
              "bufferBlocks": 10,
              "tables": [
                { "name": "student", "records": 1000, "blocks": 100,
                  "columns": [
                    { "name": "id",   "type": "int",    "distinct": 1000, "min": 1, "max": 1000 },
                    { "name": "name", "type": "string", "distinct": 900 },
                    { "name": "year", "type": "int",    "distinct": 4,    "min": 1, "max": 4 }
                  ] },
                { "name": "exam", "records": 5000, "blocks": 250,
                  "columns": [
                    { "name": "student_id", "type": "int",    "distinct": 1000 },
                    { "name": "name",       "type": "string", "distinct": 50 }
                  ] }
              ]
            }
            """;

    private final Catalog catalog = CatalogLoader.fromJson(STATS);

    private BoundQuery analyze(String sql) {
        return new SemanticAnalyzer(catalog).analyze(Parser.parse(sql));
    }

    @Test
    void validQueryIsClassified() {
        BoundQuery q = analyze("SELECT s.name FROM student s JOIN exam e ON s.id = e.student_id WHERE s.year = 2");
        assertEquals(2, q.tables().size());
        assertEquals(1, q.filters().size());
        assertEquals(1, q.joinPredicates().size());
    }

    @Test
    void constantOnTheLeftIsNormalised() {
        BoundQuery q = analyze("SELECT * FROM student WHERE 3 < year");
        assertEquals("student.year > 3", q.filters().get(0).toString());
    }

    @Test
    void missingFromIsASyntaxError() {
        SqlSyntaxException ex = assertThrows(SqlSyntaxException.class,
                () -> Parser.parse("SELECT name student WHERE id = 1"));
        assertEquals(1, ex.line());
        assertEquals(13, ex.column());
    }

    @Test
    void orIsReportedAsUnsupported() {
        SqlSyntaxException ex = assertThrows(SqlSyntaxException.class,
                () -> Parser.parse("SELECT * FROM student WHERE id = 1 OR id = 2"));
        assertTrue(ex.getMessage().contains("OR is not supported"));
    }

    @Test
    void unknownTable() {
        assertThrows(SemanticException.class, () -> analyze("SELECT * FROM teacher"));
    }

    @Test
    void unknownColumn() {
        assertThrows(SemanticException.class, () -> analyze("SELECT * FROM student WHERE age > 20"));
    }

    @Test
    void ambiguousColumn() {
        SemanticException ex = assertThrows(SemanticException.class,
                () -> analyze("SELECT name FROM student s, exam e WHERE s.id = e.student_id"));
        assertTrue(ex.getMessage().contains("ambiguous"));
    }

    @Test
    void typeMismatch() {
        assertThrows(SemanticException.class, () -> analyze("SELECT * FROM student WHERE year = 'fourth'"));
        assertThrows(SemanticException.class, () -> analyze("SELECT * FROM student WHERE name = 5"));
    }

    @Test
    void onConditionCannotUseALaterTable() {
        assertThrows(SemanticException.class,
                () -> analyze("SELECT * FROM student s JOIN exam e ON e.student_id = x.id"));
    }

    @Test
    void duplicateAlias() {
        assertThrows(SemanticException.class, () -> analyze("SELECT * FROM student s, exam s"));
    }

    @Test
    void cartesianProductProducesAWarning() {
        BoundQuery q = analyze("SELECT * FROM student, exam");
        assertTrue(q.warnings().stream().anyMatch(w -> w.contains("Cartesian")));
    }

    @Test
    void inconsistentStatisticsAreRejected() {
        String bad = STATS.replace("\"distinct\": 900", "\"distinct\": 9000");
        assertThrows(StatisticsException.class, () -> CatalogLoader.fromJson(bad));
    }
}
