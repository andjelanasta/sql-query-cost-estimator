package costestimator.semantic;

import costestimator.catalog.ColumnStats;
import costestimator.catalog.TableStats;
import costestimator.sql.Ast.CompOp;
import costestimator.sql.Ast.Literal;

import java.util.List;

/**
 * A query after semantic analysis: every name is resolved to a table or column in the
 * catalog, and every condition is classified by what it compares.
 */
public record BoundQuery(
        List<BoundTable> tables,
        List<Filter> filters,
        List<ColumnFilter> columnFilters,
        List<JoinPredicate> joinPredicates,
        List<String> outputColumns,
        BoundColumn orderBy,
        boolean orderDescending,
        List<String> warnings) {

    /** A table in FROM, identified by its alias (or its name when there is no alias). */
    public record BoundTable(String alias, TableStats stats) {
        public String describe() {
            return alias.equals(stats.name()) ? alias : stats.name() + " " + alias;
        }
    }

    /** A resolved column: the alias of its table and its statistics. */
    public record BoundColumn(String alias, ColumnStats column) {
        public String qualified() {
            return alias + "." + column.name();
        }

        @Override
        public String toString() {
            return qualified();
        }
    }

    /** {@code column op constant}, e.g. {@code s.year = 3}. Always normalised so the column is on the left. */
    public record Filter(BoundColumn column, CompOp op, Literal value) {
        @Override
        public String toString() {
            return column + " " + op.symbol() + " " + value;
        }
    }

    /** {@code column op column} where both columns belong to the same table. */
    public record ColumnFilter(BoundColumn left, CompOp op, BoundColumn right) {
        @Override
        public String toString() {
            return left + " " + op.symbol() + " " + right;
        }
    }

    /** {@code column op column} where the columns belong to different tables. */
    public record JoinPredicate(BoundColumn left, CompOp op, BoundColumn right) {

        public boolean isEquiJoin() {
            return op == CompOp.EQ;
        }

        public boolean connects(String aliasA, String aliasB) {
            return (left.alias().equals(aliasA) && right.alias().equals(aliasB))
                    || (left.alias().equals(aliasB) && right.alias().equals(aliasA));
        }

        /** The column of this predicate that belongs to the given alias. */
        public BoundColumn sideOf(String alias) {
            return left.alias().equals(alias) ? left : right;
        }

        /** The column that does not belong to the given alias. */
        public BoundColumn otherSide(String alias) {
            return left.alias().equals(alias) ? right : left;
        }

        @Override
        public String toString() {
            return left + " " + op.symbol() + " " + right;
        }
    }
}
