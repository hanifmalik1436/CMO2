package com.cmo2.assets.controller;

import com.cmo2.assets.dto.AssetDtos.SmsManyChatPushResponse;
import com.cmo2.assets.dto.AssetDtos.SmsOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.SmsPushRequest;
import com.cmo2.assets.dto.AssetDtos.SmsPushResponse;
import com.cmo2.assets.sms.SmsPublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Approved SMS campaigns, pushed into GHL custom values (sent by a GHL workflow) or ManyChat bot fields. */
@RestController
@RequestMapping("/api/assets/{assetId}/sms")
@Tag(name = "SMS campaigns")
public class SmsController {

    private final SmsPublisher sms;

    public SmsController(SmsPublisher sms) {
        this.sms = sms;
    }

    @GetMapping("/options")
    @Operation(summary = "The texts with their segment counts, the GHL slots and the workflow recipe")
    public SmsOptionsResponse options(@PathVariable Long assetId) {
        return sms.options(assetId);
    }

    @PostMapping("/push")
    @Operation(summary = "Write the texts into the customer's GHL custom values (CMO2 SMS 1…); a GHL workflow sends them")
    public SmsPushResponse push(@PathVariable Long assetId, @RequestBody(required = false) SmsPushRequest request) {
        return sms.pushToGhl(assetId, request == null ? new SmsPushRequest(false) : request);
    }

    @PostMapping("/manychat")
    @Operation(summary = "Write the texts into the customer's ManyChat bot fields, for a broadcast sent in ManyChat")
    public SmsManyChatPushResponse pushToManyChat(@PathVariable Long assetId) {
        return sms.pushToManyChat(assetId);
    }
}
