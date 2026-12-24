package com.yuuev.service;

import com.yuuev.config.AppProperties;
import com.yuuev.vo.DefaultFreeProviderVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class FreeDefaultProviderServiceTest {

    @Test
    void listsZhipuFlashFamilyFirstAndTagsReasoningAndVision() {
        AppProperties props = new AppProperties();
        props.getFreeProviders().getZhipu().setApiKey("zhipu-real-key-12345");
        props.getFreeProviders().getZhipu().setModels("glm-4.5-flash,glm-z1-flash,glm-4.1v-thinking-flash,glm-4-flash");
        props.getFreeProviders().getSiliconflow().setApiKey("sk-sf-real-key-67890");
        props.getFreeProviders().getSiliconflow().setModels("");
        props.getGuest().setDefaultLlmApiKey("sk-your-placeholder-should-be-ignored");

        FreeDefaultProviderService service = new FreeDefaultProviderService(props);
        List<DefaultFreeProviderVO> defaults = service.listAvailableDefaults();

        assertThat(defaults).hasSize(1);
        assertThat(defaults.get(0).getProviderCode()).isEqualTo("zhipu");
        assertThat(defaults.get(0).getModels()).hasSize(4);
        assertThat(defaults.get(0).getModels().get(0).getId()).isEqualTo("glm-4.5-flash");
        assertThat(defaults.get(0).getModels().get(0).isSupportsReasoning()).isTrue();
        assertThat(defaults.get(0).getModels().get(1).isSupportsReasoning()).isTrue();
        assertThat(defaults.get(0).getModels().get(2).isSupportsReasoning()).isTrue();
        assertThat(defaults.get(0).getModels().get(2).isSupportsVision()).isTrue();
        assertThat(defaults.get(0).getModels().get(3).isSupportsReasoning()).isFalse();

        Optional<FreeDefaultProviderService.ResolvedFreeProvider> primary =
                service.resolvePrimaryDefaultProvider();
        assertThat(primary).isPresent();
        assertThat(primary.get().providerCode()).isEqualTo("zhipu");
        assertThat(primary.get().modelId()).isEqualTo("glm-4.5-flash");

        Optional<FreeDefaultProviderService.ResolvedFreeProvider> fastMap =
                service.resolveFastMapProvider();
        assertThat(fastMap).isPresent();
        assertThat(fastMap.get().providerCode()).isEqualTo("zhipu");
        assertThat(fastMap.get().modelId()).isEqualTo("glm-4-flash-250414");
        assertThat(service.isSlowFreeReasoningModel("glm-4.5-flash")).isTrue();
        assertThat(service.isSlowFreeReasoningModel("glm-4-flash-250414")).isFalse();
    }

    @Test
    void returnsEmptyWhenNoFreeKeysConfigured() {
        AppProperties props = new AppProperties();
        FreeDefaultProviderService service = new FreeDefaultProviderService(props);
        assertThat(service.listAvailableDefaults()).isEmpty();
        assertThat(service.resolvePrimaryDefaultProvider()).isEmpty();
        assertThat(service.resolveDefaultProvider(null, null)).isEmpty();
    }
}
