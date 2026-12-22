package com.cmo2.ai;

/** A batched AI call of a Strange Loop cycle has its answer (or has failed): the cycle can resume. */
public record AiBatchCallFinishedEvent(Long tenantId, Long companyId, Long iterationId) {}
