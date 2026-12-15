package com.cmo2.assets.email;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EmailSequenceTest {

    @Test
    void eachEmailHeadingStartsAnEmailInTheSingleEmailLayout() {
        List<String> emails = EmailSequence.split("""
                Here is a 3-email sequence for TATP.

                Email 1 — Subject: Your options, {FirstName}
                Hi {FirstName},
                First message.

                ---
                ### **Email 2 (Day 3)**
                **Subject line:** "Still deciding?"
                Timing: 3 days after email 1
                Second message, and Email 2 will arrive soon is just text.

                Correo 3: Asunto: Última llamada
                Hola,
                Tercer mensaje.
                Botón: Llámanos
                """);

        assertThat(emails).hasSize(3);
        EmailContent one = EmailContent.parse(emails.get(0));
        assertThat(one.subject()).isEqualTo("Your options, {FirstName}");
        assertThat(one.markdown()).isEqualTo("Hi {FirstName},\nFirst message.");

        EmailContent two = EmailContent.parse(emails.get(1));
        assertThat(two.subject()).isEqualTo("Still deciding?");
        assertThat(two.markdown()).doesNotContain("Timing").contains("Email 2 will arrive soon");

        EmailContent three = EmailContent.parse(emails.get(2));
        assertThat(three.subject()).isEqualTo("Última llamada");
        assertThat(three.buttonText()).isEqualTo("Llámanos");
    }

    @Test
    void textWithoutEmailHeadingsGivesNothing() {
        assertThat(EmailSequence.split("Subject: One email\nHi there")).isEmpty();
        assertThat(EmailSequence.split(null)).isEmpty();
    }

    @Test
    void knownPlaceholdersBecomeGhlMergeFieldsAndOthersAreReported() {
        assertThat(MergeFields.toGhl("Hi {FirstName} {last_name}, {{first_name}} / {{ contact.property_address }} / {First Name}"))
                .isEqualTo("Hi {{contact.first_name}} {{contact.last_name}}, {{contact.first_name}} / "
                        + "{{contact.property_address}} / {{contact.first_name}}");
        assertThat(MergeFields.unknown("Check-in on {PropertyAddress}", "Hi {FirstName}, {{county}}", null))
                .containsExactly("{PropertyAddress}", "{{county}}");

        EmailContent c = EmailContent.parse("Subject: Hi {FirstName}\n\nAbout {PropertyAddress}.");
        assertThat(c.problem()).contains("{PropertyAddress}").doesNotContain("{FirstName}");
        assertThat(c.ghlSubject()).isEqualTo("Hi {{contact.first_name}}");
    }
}
