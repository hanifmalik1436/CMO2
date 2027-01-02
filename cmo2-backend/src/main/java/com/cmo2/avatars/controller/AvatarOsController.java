package com.cmo2.avatars.controller;

import com.cmo2.assets.dto.AssetDtos.AssetResponse;
import com.cmo2.avatars.os.AvatarOsDtos.EditRequest;
import com.cmo2.avatars.os.AvatarOsDtos.FileText;
import com.cmo2.avatars.os.AvatarOsDtos.OfferDraft;
import com.cmo2.avatars.os.AvatarOsDtos.OfferDraftRequest;
import com.cmo2.avatars.os.AvatarOsDtos.HandoffRequest;
import com.cmo2.avatars.os.AvatarOsDtos.MessageRequest;
import com.cmo2.avatars.os.AvatarOsDtos.OfferRequest;
import com.cmo2.avatars.os.AvatarOsDtos.SkipOfferRequest;
import com.cmo2.avatars.os.AvatarOsDtos.Overview;
import com.cmo2.avatars.os.AvatarOsDtos.StartRequest;
import com.cmo2.avatars.os.AvatarOsDtos.WorkDetail;
import com.cmo2.avatars.os.AvatarOsService;
import com.cmo2.avatars.os.AvatarOsStep;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;

@RestController
@RequestMapping("/api")
@Tag(name = "Avatar OS")
public class AvatarOsController {

    private final AvatarOsService os;

    public AvatarOsController(AvatarOsService os) {
        this.os = os;
    }

    @GetMapping("/companies/{companyId}/avatar-os")
    @Operation(summary = "The customer's Avatar OS: core offer, chosen messaging, and every step's runs")
    public Overview overview(@PathVariable Long companyId) {
        return os.overview(companyId);
    }

    @PutMapping("/companies/{companyId}/avatar-os/offer")
    @Operation(summary = "Save the customer's core offer in full (OWNER/ADMIN); every AI call gets it")
    public Overview saveOffer(@PathVariable Long companyId, @Valid @RequestBody OfferRequest request) {
        os.saveOffer(companyId, request.text());
        return os.overview(companyId);
    }

    @PutMapping("/companies/{companyId}/avatar-os/offer/skip")
    @Operation(summary = "Skip the core offer for now, or take the skip back (OWNER/ADMIN); saving an offer clears it")
    public Overview skipOffer(@PathVariable Long companyId, @Valid @RequestBody SkipOfferRequest request) {
        os.skipOffer(companyId, request.skipped());
        return os.overview(companyId);
    }

    @PostMapping("/companies/{companyId}/avatar-os/offer/draft")
    @Operation(summary = "Draft the core offer from the customer's website for the owner to check (OWNER/ADMIN); nothing is saved")
    public OfferDraft draftOffer(@PathVariable Long companyId,
                                 @Valid @RequestBody(required = false) OfferDraftRequest request) {
        return os.draftOffer(companyId, request == null ? null : request.pageText());
    }

    @PostMapping(value = "/companies/{companyId}/avatar-os/read-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Read a text, PDF or Word file, or transcribe a recording, to paste into a step")
    public FileText readFile(@PathVariable Long companyId, @RequestPart("file") MultipartFile file) throws IOException {
        return os.readFile(companyId, file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @PostMapping("/companies/{companyId}/avatar-os/{step}")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start a step; it's written in the background (Story Miner starts a conversation instead)")
    public WorkDetail start(@PathVariable Long companyId, @PathVariable AvatarOsStep step, @Valid @RequestBody StartRequest request) {
        return os.start(companyId, step, request);
    }

    @GetMapping("/avatar-os/works/{workId}")
    @Operation(summary = "One run of a step, with its result and conversation")
    public WorkDetail get(@PathVariable Long workId) {
        return os.get(workId);
    }

    @PatchMapping("/avatar-os/works/{workId}/sections")
    @Operation(summary = "Edit one section (or the summary, as section \"Summary\")")
    public WorkDetail edit(@PathVariable Long workId, @Valid @RequestBody EditRequest request) {
        return os.edit(workId, request.section(), request.body());
    }

    @PostMapping("/avatar-os/works/{workId}/retry")
    @Operation(summary = "Try a failed run again with the same material")
    public WorkDetail retry(@PathVariable Long workId) {
        return os.retry(workId);
    }

    @PostMapping("/avatar-os/works/{workId}/use")
    @Operation(summary = "Use this run for the customer (OWNER/ADMIN): later steps read it; brand story and positioning reach every AI call")
    public WorkDetail use(@PathVariable Long workId) {
        return os.useForCustomer(workId);
    }

    @DeleteMapping("/avatar-os/works/{workId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a run (OWNER/ADMIN)")
    public void delete(@PathVariable Long workId) {
        os.delete(workId);
    }

    @PostMapping("/avatar-os/works/{workId}/messages")
    @Operation(summary = "Send a message in Story Miner, or a follow-up question on referral partners")
    public WorkDetail message(@PathVariable Long workId, @Valid @RequestBody MessageRequest request) {
        return os.chat(workId, request.content());
    }

    @PostMapping("/avatar-os/works/{workId}/write-up")
    @Operation(summary = "Story Miner: write the story bank from the conversation, in the background")
    public WorkDetail writeUp(@PathVariable Long workId) {
        return os.writeUp(workId);
    }

    @PostMapping("/avatar-os/works/{workId}/to-ebook")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Send a lead magnet to Approvals as an eBook draft")
    public AssetResponse toEbook(@PathVariable Long workId) {
        return os.toEbook(workId);
    }

    @PostMapping("/avatar-os/works/{workId}/to-landing-page")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Write a landing page draft for a lead magnet (it waits in Approvals)")
    public AssetResponse toLandingPage(@PathVariable Long workId, @Valid @RequestBody(required = false) HandoffRequest request) {
        return os.toLandingPage(workId, request == null ? null : request.notes());
    }

    @PostMapping("/avatar-os/works/{workId}/to-emails")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Write an email sequence draft for people who downloaded a lead magnet (it waits in Approvals)")
    public AssetResponse toEmails(@PathVariable Long workId, @Valid @RequestBody(required = false) HandoffRequest request) {
        return os.toEmails(workId, request == null ? null : request.notes());
    }
}
