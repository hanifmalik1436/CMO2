package com.cmo2.customers.service;

import com.cmo2.ai.PromptRegistry;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LeadCaptureServiceTest {

    @Test
    void campaignsGetASlugAndFormLinksGetTrackingValues() {
        assertThat(LeadCaptureService.slug("Spring check-in!")).isEqualTo("spring-check-in");
        assertThat(LeadCaptureService.slug("Bienvenida Año Nuevo")).isEqualTo("bienvenida-ano-nuevo");
        assertThat(LeadCaptureService.slug("x".repeat(60))).hasSize(40);
        assertThat(LeadCaptureService.withTracking("https://forms.acme.com/f/1", "Spring check-in"))
                .isEqualTo("https://forms.acme.com/f/1?utm_source=sms&utm_campaign=spring-check-in");
        assertThat(LeadCaptureService.withTracking("https://forms.acme.com/f/1?lang=en#top", "x"))
                .isEqualTo("https://forms.acme.com/f/1?lang=en&utm_source=sms&utm_campaign=x#top");
    }

    @Test
    void onlyManyChatHostsAreManyChatLinks() {
        assertThat(LeadCaptureService.manyChatLink("https://m.me/acmefitness?ref=sms")).isTrue();
        assertThat(LeadCaptureService.manyChatLink("https://ig.me/m/acmefitness")).isTrue();
        assertThat(LeadCaptureService.manyChatLink("https://app.manychat.com/fb123/ref")).isTrue();
        assertThat(LeadCaptureService.manyChatLink("http://m.me/acme")).isFalse();
        assertThat(LeadCaptureService.manyChatLink("https://evilm.me/acme")).isFalse();
        assertThat(LeadCaptureService.manyChatLink("https://m.me.evil.com/x")).isFalse();
    }

    @Test
    void onlySmsCampaignsAreToldAboutTheLink() {
        PromptRegistry prompts = new PromptRegistry();
        assertThat(prompts.forGeneration("SMS_CAMPAIGN", "SMS Campaign", "Acme", "", "brief", true).userPrompt()).contains("{{capture_link}}");
        assertThat(prompts.forGeneration("SMS_CAMPAIGN", "SMS Campaign", "Acme", "", "brief", false).userPrompt()).doesNotContain("{{capture_link}}");
        assertThat(prompts.forGeneration("EMAIL", "Email", "Acme", "", "brief", true).userPrompt()).doesNotContain("{{capture_link}}");
    }
}
