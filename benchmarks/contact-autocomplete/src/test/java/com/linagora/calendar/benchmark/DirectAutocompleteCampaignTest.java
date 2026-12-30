package com.linagora.calendar.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class DirectAutocompleteCampaignTest {
    @Test
    void shouldRejectInvalidOrNonIncreasingRates() {
        for (String rates : new String[]{"", "100,100", "200,100", "0", "10001"}) {
            assertThatThrownBy(() -> DirectAutocompleteCampaign.rates(rates)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void shouldKeepDriverSaturationInconclusive() {
        var saturated = new DirectAutocompleteLoadRunner.Result(100, 100, 100, 0, 0,
            100, 1, 1, 1, 1, 1, 10, 0, 3.9, 1, 0);
        assertThat(DirectAutocompleteCampaign.valid(saturated, 100, 1)).isFalse();
    }

    @Test
    void shouldCreateAReproducibleMixedDatasetPlan() {
        var config = new ContactAutocompleteDatasetProvisioner.Config(1783, 3, 2, 2, 10, 20, 10_000);

        List<ContactAutocompleteDatasetProvisioner.CollectionPlan> first = ContactAutocompleteDatasetProvisioner.createPlan(config);
        List<ContactAutocompleteDatasetProvisioner.CollectionPlan> second = ContactAutocompleteDatasetProvisioner.createPlan(config);

        assertThat(first).isEqualTo(second);
        assertThat(first).hasSize(6);
        assertThat(first).allSatisfy(collection -> assertThat(collection.physicalDocuments())
            .isBetween(10, 20));
    }

    @Test
    void shouldRejectAProfileWhoseMinimumSizeExceedsTheDocumentBudget() {
        var config = new ContactAutocompleteDatasetProvisioner.Config(1783, 35, 500, 2_000, 100, 2_000, 1_000_000);

        assertThatThrownBy(config::validate)
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Minimum dataset size 1750000");
    }
}
