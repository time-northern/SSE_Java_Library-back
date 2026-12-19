package com.sse.library.category;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CategoryHeatServiceTest {
    @Test
    void computesLogarithmicHeatWithCappedDecayAndZeroFloor() {
        assertThat(CategoryHeatService.score(100, 0, 0, 10)).isEqualTo(1.5);
        assertThat(CategoryHeatService.score(100, 0, 0, 60)).isEqualTo(0.5);
        assertThat(CategoryHeatService.score(0, 0, 0, 10)).isZero();
    }
}
