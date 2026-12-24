package com.cmo2.assets.controller;

import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.dto.AssetDtos.VoiceAgentOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.VoicePushRequest;
import com.cmo2.assets.voice.VoiceAgentPublisher;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Approved Voice AI agents, pushed to the customer's GoHighLevel Voice AI. */
@RestController
@RequestMapping("/api/assets/{assetId}/voice-agent")
@Tag(name = "Voice AI agents")
public class VoiceAgentController {

    private final VoiceAgentPublisher voice;

    public VoiceAgentController(VoiceAgentPublisher voice) {
        this.voice = voice;
    }

    @GetMapping("/options")
    @Operation(summary = "The customer's GHL Voice AI agents, numbers, calendars and workflows, and the agent as GHL will get it")
    public VoiceAgentOptionsResponse options(@PathVariable Long assetId) {
        return voice.options(assetId);
    }

    @PostMapping("/push")
    @Operation(summary = "Create or update the agent in GHL; a phone number makes it answer real calls")
    public DeploymentResponse push(@PathVariable Long assetId, @Valid @RequestBody VoicePushRequest request) {
        return voice.push(assetId, request);
    }
}
