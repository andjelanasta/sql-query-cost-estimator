package costestimator;

import costestimator.catalog.IndexInfo;
import costestimator.cost.CostModel;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CostModelTest {

    @Test
    void linearScanReadsEveryBlock() {
        assertEquals(1000, CostModel.linearScan(1000).cost());
    }

    @Test
    void linearScanOnKeyReadsHalfTheFileOnAverage() {
        assertEquals(500, CostModel.linearScanKey(1000).cost());
        assertEquals(3, CostModel.linearScanKey(5).cost());
    }

    @Test
    void binarySearch() {
        // ⌈log₂ 1000⌉ = 10, plus 5 matching blocks, minus the block already read by the search
        assertEquals(14, CostModel.binarySearch(1000, 5).cost());
    }

    @Test
    void primaryIndexOnKey() {
        IndexInfo index = new IndexInfo("id", IndexInfo.Kind.BTREE, true, 3);
        assertEquals(4, CostModel.indexLookup(index, 1, 10, true).cost());
    }

    @Test
    void primaryIndexReadsConsecutiveBlocks() {
        IndexInfo index = new IndexInfo("course_id", IndexInfo.Kind.BTREE, true, 2);
        // h + ⌈125 / 20⌉ = 2 + 7
        assertEquals(9, CostModel.indexLookup(index, 125, 20, false).cost());
    }

    @Test
    void secondaryIndexReadsOneBlockPerRecord() {
        IndexInfo index = new IndexInfo("year", IndexInfo.Kind.BTREE, false, 2);
        assertEquals(2502, CostModel.indexLookup(index, 2500, 10, false).cost());
    }

    @Test
    void hashIndexReadsOneBucket() {
        IndexInfo index = new IndexInfo("dept_id", IndexInfo.Kind.HASH, false, 0);
        assertEquals(501, CostModel.indexLookup(index, 500, 10, false).cost());
    }

    @Test
    void externalSortIsFreeWhenTheInputFitsInMemory() {
        assertEquals(0, CostModel.externalSort(12, 12).cost());
    }

    @Test
    void externalSortCountsMergePasses() {
        // 500 blocks, M = 12: 42 runs, ⌈log₁₁ 42⌉ = 2 passes, 2 · 500 · 2
        assertEquals(2000, CostModel.externalSort(500, 12).cost());
        // 100 blocks, M = 12: 9 runs, one pass
        assertEquals(200, CostModel.externalSort(100, 12).cost());
    }

    @Test
    void hashJoinPasses() {
        assertEquals(1, CostModel.hashJoinPasses(50, 12));
        assertEquals(2, CostModel.hashJoinPasses(500, 12));
    }

    @Test
    void logarithms() {
        assertEquals(10, CostModel.log2Ceil(1000));
        assertEquals(10, CostModel.log2Ceil(1024));
        assertEquals(11, CostModel.log2Ceil(1025));
        assertEquals(2, CostModel.logCeil(42, 11));
        assertEquals(1, CostModel.logCeil(11, 11));
        assertEquals(0, CostModel.logCeil(1, 11));
    }
}
