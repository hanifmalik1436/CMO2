package com.cmo2.avatars.controller;

import com.cmo2.avatars.domain.AvatarStep;
import com.cmo2.avatars.dto.AvatarDtos.CombineRequest;
import com.cmo2.avatars.dto.AvatarDtos.EditSectionRequest;
import com.cmo2.avatars.dto.AvatarDtos.RunDetail;
import com.cmo2.avatars.dto.AvatarDtos.RunSummary;
import com.cmo2.avatars.dto.AvatarDtos.StartRunRequest;
import com.cmo2.avatars.service.AvatarLabService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name = "Avatar Lab")
public class AvatarLabController {

    private final AvatarLabService lab;

    public AvatarLabController(AvatarLabService lab) {
        this.lab = lab;
    }

    @GetMapping("/companies/{companyId}/avatar-runs")
    @Operation(summary = "The customer's avatar attempts, newest first")
    public List<RunSummary> list(@PathVariable Long companyId) {
        return lab.list(companyId);
    }

    @PostMapping("/companies/{companyId}/avatar-runs")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start an attempt from reviews; its sections are written in the background")
    public RunDetail start(@PathVariable Long companyId, @Valid @RequestBody StartRunRequest request) {
        return lab.start(companyId, request);
    }

    @PostMapping("/companies/{companyId}/avatar-runs/combine")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Combine 2 to 5 finished attempts into a master avatar, written in the background")
    public RunDetail combine(@PathVariable Long companyId, @Valid @RequestBody CombineRequest request) {
        return lab.combine(companyId, request);
    }

    @GetMapping("/avatar-runs/{runId}")
    @Operation(summary = "An attempt with the sections written so far")
    public RunDetail get(@PathVariable Long runId) {
        return lab.get(runId);
    }

    @PutMapping("/avatar-runs/{runId}/sections/{step}")
    @Operation(summary = "Edit a section")
    public RunDetail edit(@PathVariable Long runId, @PathVariable AvatarStep step, @Valid @RequestBody EditSectionRequest request) {
        return lab.edit(runId, step, request.text());
    }

    @PostMapping("/avatar-runs/{runId}/rerun")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Start a new attempt that rewrites this section and the ones after it")
    public RunDetail rerun(@PathVariable Long runId, @RequestParam AvatarStep from) {
        return lab.rerun(runId, from);
    }

    @PostMapping("/avatar-runs/{runId}/continue")
    @Operation(summary = "Continue an attempt that stopped")
    public RunDetail resume(@PathVariable Long runId) {
        return lab.resume(runId);
    }

    @PostMapping("/avatar-runs/{runId}/sample-post")
    @Operation(summary = "Write a sample post from this attempt (never published)")
    public RunDetail samplePost(@PathVariable Long runId) {
        return lab.samplePost(runId);
    }

    @PostMapping("/avatar-runs/{runId}/save-to-profile")
    @Operation(summary = "Save this as the primary avatar, the one every AI call gets (OWNER/ADMIN)")
    public RunDetail saveToProfile(@PathVariable Long runId) {
        return lab.saveToProfile(runId);
    }

    @PostMapping("/avatar-runs/{runId}/save")
    @Operation(summary = "Keep this among the saved avatars; it becomes primary if asked or if there is none (OWNER/ADMIN)")
    public RunDetail save(@PathVariable Long runId, @RequestParam(defaultValue = "false") boolean primary) {
        return lab.save(runId, primary);
    }

    @DeleteMapping("/avatar-runs/{runId}/save")
    @Operation(summary = "Take this off the saved avatars; not the primary one (OWNER/ADMIN)")
    public RunDetail unsave(@PathVariable Long runId) {
        return lab.unsave(runId);
    }

    @PostMapping("/avatar-runs/{runId}/primary")
    @Operation(summary = "Make this the primary avatar and put it in the profile (OWNER/ADMIN)")
    public RunDetail makePrimary(@PathVariable Long runId) {
        return lab.makePrimary(runId);
    }

    @PostMapping("/avatar-runs/{runId}/rewrite-final")
    @Operation(summary = "Write the final avatar again from the steps as they are now, in the background")
    public RunDetail rewriteFinal(@PathVariable Long runId) {
        return lab.rewriteFinal(runId);
    }

    @PostMapping("/avatar-runs/{runId}/to-notion")
    @Operation(summary = "Put this avatar in Notion under the customer's page (OWNER/ADMIN)")
    public RunDetail toNotion(@PathVariable Long runId) {
        return lab.toNotion(runId);
    }

    @DeleteMapping("/avatar-runs/{runId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete an attempt (OWNER/ADMIN); the saved avatar stays")
    public void delete(@PathVariable Long runId) {
        lab.delete(runId);
    }
}
