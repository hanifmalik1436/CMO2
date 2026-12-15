package com.cmo2.assets.email;

import com.cmo2.integrations.gohighlevel.GhlEmail.Contact;
import com.cmo2.integrations.gohighlevel.GhlEmail.Contacts;

import java.time.Instant;
import java.util.List;

/** Where an email goes: the customer's live GoHighLevel, or a simulation for demo connections. */
public interface EmailChannel {

    boolean live();

    List<String> tags(Long companyId);

    Contacts contacts(Long companyId, String query, int maxPages);

    Contact contactByEmail(Long companyId, String email);

    String uploadMedia(Long companyId, String fileName, String mimeType, byte[] bytes);

    String saveTemplate(Long companyId, String templateId, String name, String html, String previewText);

    String send(Long companyId, String contactId, String subject, String html, List<String> attachmentUrls,
                Instant at, String approvalRef);

    void cancel(Long companyId, String messageId);
}
