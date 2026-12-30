package com.cmo2.customers.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class LeadCaptureDtos {

    private LeadCaptureDtos() {}

    /** A form in the customer's GHL sub-account. */
    public record LeadCaptureForm(String id, String name) {}

    public record LeadCaptureResponse(
            String mode,
            String formId,
            String formName,
            String formUrl,
            String manyChatUrl,
            /** The link a campaign would use, shown with an example campaign; null when none is set. */
            String exampleLink,
            boolean live,
            List<LeadCaptureForm> forms,
            /** Why the forms couldn't be listed, e.g. a missing scope or no GHL connection. */
            String formsProblem,
            boolean manyChatConnected,
            List<String> ghlRecipe,
            List<String> manyChatRecipe) {}

    /** The owner's choice. Only the fields of the chosen mode are checked; the others are kept for switching back. */
    public record LeadCaptureRequest(
            @NotBlank @Pattern(regexp = "NONE|GHL_FORM|MANYCHAT") String mode,
            @Size(max = 64) String formId,
            @Size(max = 512) String formUrl,
            @Size(max = 512) String manyChatUrl) {}
}
