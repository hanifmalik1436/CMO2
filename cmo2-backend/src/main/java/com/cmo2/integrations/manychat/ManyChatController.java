package com.cmo2.integrations.manychat;

import com.cmo2.integrations.manychat.ManyChatService.Status;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A customer's own ManyChat account (API key), for pushing approved SMS texts into its bot fields. */
@RestController
@RequestMapping("/api/companies/{companyId}/manychat")
@Tag(name = "ManyChat")
public class ManyChatController {

    private final ManyChatService manyChat;

    public ManyChatController(ManyChatService manyChat) {
        this.manyChat = manyChat;
    }

    /** The key from the customer's ManyChat → Settings → API. */
    public record ConnectRequest(@NotBlank @Size(max = 500) String apiKey) {}

    @GetMapping
    @Operation(summary = "Whether the customer's ManyChat account is connected (the key shows as its last 4 characters)")
    public Status status(@PathVariable Long companyId) {
        return manyChat.status(companyId);
    }

    @PutMapping
    @Operation(summary = "Check the ManyChat API key with ManyChat, then store it encrypted")
    public Status connect(@PathVariable Long companyId, @Valid @RequestBody ConnectRequest request) {
        return manyChat.connect(companyId, request.apiKey());
    }

    @DeleteMapping
    @Operation(summary = "Remove the stored ManyChat key")
    public ResponseEntity<Void> disconnect(@PathVariable Long companyId) {
        manyChat.disconnect(companyId);
        return ResponseEntity.noContent().build();
    }
}
