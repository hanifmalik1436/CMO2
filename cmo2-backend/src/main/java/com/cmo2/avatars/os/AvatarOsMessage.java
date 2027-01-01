package com.cmo2.avatars.os;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

/** One turn of an Avatar OS chat step: the owner's message (USER) or the AI's (ASSISTANT). */
@Entity
@Table(name = "avatar_os_messages")
@Getter
@Setter
public class AvatarOsMessage extends BaseTenantEntity {

    public static final String USER = "USER";
    public static final String ASSISTANT = "ASSISTANT";

    @Column(name = "work_id", nullable = false)
    private Long workId;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(nullable = false, columnDefinition = "LONGTEXT")
    private String content;
}
