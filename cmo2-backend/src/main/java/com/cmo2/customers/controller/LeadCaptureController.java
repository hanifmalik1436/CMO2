package com.cmo2.customers.controller;

import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureRequest;
import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureResponse;
import com.cmo2.customers.service.LeadCaptureService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The customer's lead capture link (a GHL form or a ManyChat link), used in SMS campaigns. */
@RestController
@RequestMapping("/api/companies/{companyId}/lead-capture")
@Tag(name = "Lead capture")
public class LeadCaptureController {

    private final LeadCaptureService capture;

    public LeadCaptureController(LeadCaptureService capture) {
        this.capture = capture;
    }

    @GetMapping
    @Operation(summary = "The lead capture setting, the customer's GHL forms and the set-up recipes")
    public LeadCaptureResponse get(@PathVariable Long companyId) {
        return capture.options(companyId);
    }

    @PutMapping
    @Operation(summary = "Set the lead capture link: a GHL form (chosen or pasted), a ManyChat link, or none")
    public LeadCaptureResponse save(@PathVariable Long companyId, @Valid @RequestBody LeadCaptureRequest request) {
        return capture.save(companyId, request);
    }
}
