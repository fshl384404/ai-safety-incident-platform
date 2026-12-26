package edu.course.aisafety.platform;

import org.junit.jupiter.api.Test;
import java.util.Map;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.assertEquals;

class RelatedEventAlgorithmTest {
    @Test void weightedJaccardUsesWeightsForSharedAndDistinctTags(){
        var weights=Map.of(1L,3,2L,2,3L,2,4L,1);
        assertEquals(5.0/7.0,PlatformController.weightedJaccard(Set.of(1L,2L),Set.of(1L,2L,3L),weights),1e-9);
        assertEquals(0.0,PlatformController.weightedJaccard(Set.of(1L),Set.of(2L),weights));
    }

    @Test void weightedJaccardReturnsZeroForEmptyTagSets(){
        assertEquals(0.0,PlatformController.weightedJaccard(Set.of(),Set.of(),Map.of()));
    }
}
