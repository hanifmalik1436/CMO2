package com.cmo2.assets.controller;

import com.cmo2.assets.chat.ChatAgentPublisher;
import com.cmo2.assets.dto.AssetDtos.ChatAgentOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.ChatPushRequest;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Approved chatbot scripts, pushed to the customer's GoHighLevel Conversation AI as chat agents. */
@RestController
@RequestMapping("/api/assets/{assetId}/chat-agent")
@Tag(name = "Chat agents")
public class ChatAgentController {

    private final ChatAgentPublisher chat;

    public ChatAgentController(ChatAgentPublisher chat) {
        this.chat = chat;
    }

    @GetMapping("/options")
    @Operation(summary = "The customer's GHL chat agents, calendars, workflows and users, and the agent as GHL will get it")
    public ChatAgentOptionsResponse options(@PathVariable Long assetId) {
        return chat.options(assetId);
    }

    @PostMapping("/push")
    @Operation(summary = "Create or update the chat agent and its FAQ knowledge base in GHL; auto-pilot replies to real contacts")
    public DeploymentResponse push(@PathVariable Long assetId, @Valid @RequestBody ChatPushRequest request) {
        return chat.push(assetId, request);
    }
}
