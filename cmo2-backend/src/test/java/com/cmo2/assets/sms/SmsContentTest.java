package com.cmo2.assets.sms;

import com.cmo2.ai.provider.StubAiProvider;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SmsContentTest {

    private static String campaign(String... texts) {
        StringBuilder sb = new StringBuilder("Campaign: Spring offer\n\n");
        for (int i = 0; i < texts.length; i++) {
            sb.append("## SMS ").append(i + 1).append("\nSend: day ").append(i * 2).append("\nText: ").append(texts[i]).append("\n\n");
        }
        return sb.toString();
    }

    @Test
    void readsTheLayoutInEnglishAndSpanish() {
        SmsContent demo = SmsContent.parse(StubAiProvider.smsCampaign());
        assertThat(demo.name()).isEqualTo("New client welcome");
        assertThat(demo.texts()).hasSize(4);
        assertThat(demo.texts()).extracting(SmsContent.Sms::day).containsExactly(0, 2, 5, 9);
        assertThat(demo.dripDays()).isEqualTo(10);
        assertThat(demo.problem()).isNull();
        assertThat(demo.warnings()).isEmpty();

        SmsContent es = SmsContent.parse("""
                **Campaña:** Bienvenida

                ## Mensaje 1
                **Enviar:** día 0
                **Texto:** Hola {{first_name}}, somos el estudio. ¿Reservamos tu sesión?
                Responde BAJA para no recibir más.

                ## SMS 2
                Enviar: día 3
                Texto: "¿Seguimos?"
                """);
        assertThat(es.name()).isEqualTo("Bienvenida");
        assertThat(es.texts()).hasSize(2);
        assertThat(es.texts().get(0).text()).isEqualTo("Hola {{first_name}}, somos el estudio. ¿Reservamos tu sesión? Responde BAJA para no recibir más.");
        assertThat(es.texts().get(1).text()).isEqualTo("¿Seguimos?");
        assertThat(es.texts().get(1).day()).isEqualTo(3);
        assertThat(es.problem()).isNull();
        // 'ó' isn't GSM-7, so the first text is Unicode.
        assertThat(es.warnings()).anyMatch(w -> w.startsWith("SMS 1 has 'ó'"));
    }

    @Test
    void countsSegmentsLikeCarriers() {
        assertThat(SmsContent.segments("a".repeat(160))).isEqualTo(1);
        assertThat(SmsContent.segments("a".repeat(161))).isEqualTo(2);
        assertThat(SmsContent.segments("a".repeat(306))).isEqualTo(2);
        assertThat(SmsContent.segments("a".repeat(307))).isEqualTo(3);
        // Extension characters take two units.
        assertThat(SmsContent.segments("€".repeat(80))).isEqualTo(1);
        assertThat(SmsContent.segments("€".repeat(81))).isEqualTo(2);
        // One non-GSM character makes the whole text Unicode: 70, then 67 per part.
        assertThat(SmsContent.segments("á" + "a".repeat(69))).isEqualTo(1);
        assertThat(SmsContent.segments("á" + "a".repeat(70))).isEqualTo(2);
        assertThat(SmsContent.segments("á" + "a".repeat(133))).isEqualTo(2);
        assertThat(SmsContent.segments("á" + "a".repeat(134))).isEqualTo(3);
        assertThat(SmsContent.plain("Hi there!")).isTrue();
        assertThat(SmsContent.plain("Hi 😀")).isFalse();
        // {{first_name}} is counted as a 9-letter name.
        assertThat(SmsContent.length("Hi {{first_name}}")).isEqualTo(12);
        assertThat(SmsContent.forGhl("Hi {{first_name}}, ok")).isEqualTo("Hi {{contact.first_name}}, ok");
        assertThat(SmsContent.forManyChat("Hi {{first_name}}, ok")).isEqualTo("Hi, ok");
    }

    @Test
    void refusesWhatCantBeSentAsWritten() {
        Map<String, String> cases = Map.of(
                "# SMS Drip\n1. Hi {{first_name}}! Reply STOP to opt out", "isn't in the SMS layout",
                campaign("Hi, reply STOP to opt out", "x".repeat(321)), "SMS 2 is 321 characters long",
                campaign("Hi {{first_name}}, grab {{offer}}. Reply STOP to opt out"), "uses {{offer}}",
                campaign("Hi there, want a time?"), "must tell people how to opt out",
                campaign("Reply STOP to opt out", ""), "SMS 2 has no text",
                "Campaign: x\n## SMS 1\nSend: day 3\nText: Reply STOP to opt out\n## SMS 2\nSend: day 1\nText: hi", "before the text above it",
                "Campaign: x\n## SMS 1\nText: Reply STOP to opt out", "has no send day");
        cases.forEach((body, problem) -> assertThat(SmsContent.parse(body).problem()).as(body).contains(problem));

        String[] eleven = new String[11];
        java.util.Arrays.fill(eleven, "Reply STOP to opt out");
        assertThat(SmsContent.parse(campaign(eleven)).problem()).contains("keep it to 10");
        assertThat(SmsContent.parse(campaign("Hi {{ First_Name }}, Reply STOP to opt out")).problem()).isNull();

        SmsContent longOne = SmsContent.parse(campaign("Reply STOP to opt out. " + "a".repeat(200)));
        assertThat(longOne.problem()).isNull();
        assertThat(longOne.warnings()).containsExactly("SMS 1 goes out as 2 parts, and each part is billed.");
    }

    @Test
    void recipesUseGhlsFieldKeysAndWaitBetweenTexts() {
        SmsContent c = SmsContent.parse(StubAiProvider.smsCampaign());
        List<String> steps = SmsPublisher.ghlRecipe(c, false, Map.of("cmo2 sms 1", "{{ custom_values.cmo2_sms_1 }}"));
        assertThat(steps).contains("Trigger: Contact Tag added, tag \"cmo2-sms\".", "Send SMS with the message {{ custom_values.cmo2_sms_1 }}.",
                "Wait 2 days.", "Wait 3 days.", "Wait 4 days.", "Send SMS with the message {{ custom_values.cmo2_sms_4 }}.");
        assertThat(SmsPublisher.mergeField("CMO2 SMS ES 2", "cmo2_sms_es_2")).isEqualTo("{{ custom_values.cmo2_sms_es_2 }}");
        assertThat(SmsPublisher.ghlRecipe(c, true, Map.of()).get(1)).contains("cmo2-sms-es");
        assertThat(SmsPublisher.manyChatFields(c, false)).containsExactly("cmo2_sms_1", "cmo2_sms_2", "cmo2_sms_3", "cmo2_sms_4", "cmo2_sms_campaign");
        assertThat(SmsPublisher.manyChatRecipe(c, false).get(3)).contains("cmo2_sms_2 on day 2", "cmo2_sms_4 on day 9");
    }

    @Test
    void theLeadCaptureLinkIsAllowedOnceAndCountedAtItsRealLength() {
        String link = "https://api.leadconnectorhq.com/widget/form/abc123?utm_source=sms&utm_campaign=free-guide-offer";
        SmsContent c = SmsContent.parse(StubAiProvider.smsCampaignWithLink());
        assertThat(c.usesLink()).isTrue();
        assertThat(c.problem()).contains("set it on the customer's page first");
        assertThat(c.problem(link)).isNull();

        String first = c.texts().get(0).text();
        assertThat(SmsContent.forGhl(first, link)).contains("here: " + link + " Reply STOP").contains("{{contact.first_name}}")
                .doesNotContain("capture_link");
        assertThat(SmsContent.forManyChat(first, link)).startsWith("Hi, it's the team").contains(link);
        assertThat(SmsContent.length(first, link)).isEqualTo(SmsContent.length(first.replace("{{capture_link}}", link)));
        // The link makes SMS 1 a two-part text, and the warning says so.
        assertThat(SmsContent.segments(first, link)).isEqualTo(2);
        assertThat(c.warnings(link)).contains("SMS 1 goes out as 2 parts, and each part is billed.");
        // Without a known link a typical-length stand-in is counted.
        assertThat(SmsContent.length(first, null)).isEqualTo(SmsContent.length(first.replace("{{capture_link}}", SmsContent.LINK_STAND_IN)));

        assertThat(SmsContent.parse(campaign("Tap {{capture_link}} or reply STOP to opt out", "Again: {{ Capture_Link }}"))
                .problem(link)).contains("appears 2 times");
        assertThat(SmsContent.parse(campaign("Tap {{capture_link}}. Reply STOP to opt out", "x".repeat(200) + " {{capture_link}}"))
                .problem(link)).contains("appears 2 times");
        assertThat(SmsContent.parse(campaign("Reply STOP to opt out. " + "a".repeat(220) + " {{capture_link}}")).problem(link))
                .contains("characters long");
        // A draft without the link doesn't need one.
        assertThat(SmsContent.parse(StubAiProvider.smsCampaign()).usesLink()).isFalse();
    }
}
