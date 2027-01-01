package com.cmo2.docs.service;

import com.cmo2.docs.client.DocClientException;
import com.cmo2.docs.client.NotionClient;
import com.cmo2.docs.client.NotionClient.NotionPage;
import com.cmo2.docs.client.NotionClient.NotionParent;
import com.cmo2.docs.domain.CompanyDocTargets;
import com.cmo2.docs.domain.DocProvider;
import com.cmo2.shared.exceptions.ApiException;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Stage 1 (Avatar Lab): puts a finished customer avatar in the owner's Notion, under the customer's Notion page,
 * with one sub-page per research step. An export the owner asks for; it writes nothing in CMO²'s own tables.
 */
@Service
public class NotionAvatarExport {

    /** One sub-page: its title and body (light Markdown). */
    public record Section(String title, String body) {}

    private final DocConnectionService connections;
    private final DocTargetService targets;
    private final NotionClient notion;

    public NotionAvatarExport(DocConnectionService connections, DocTargetService targets, NotionClient notion) {
        this.connections = connections;
        this.targets = targets;
        this.notion = notion;
    }

    /**
     * Internal (the caller checks the role): creates the page and its sub-pages and returns the page's URL.
     *
     * @throws ApiException 400 when Notion isn't connected, the customer has no Notion page, or Notion refuses
     */
    public String export(Long tenantId, Long companyId, String title, String body, List<Section> sections) {
        DocConnectionService.Resolved conn = connections.resolve(tenantId, DocProvider.NOTION)
                .orElseThrow(() -> ApiException.badRequest("Connect Notion in Settings → Workspace tools first"));
        String pageId = targets.find(tenantId, companyId).map(CompanyDocTargets::getNotionPageId)
                .filter(id -> !id.isBlank())
                .orElseThrow(() -> ApiException.badRequest(
                        "This customer has no Notion page yet: set up its workspace pages on the Customers page"));
        try {
            NotionPage page = notion.createPage(conn.secret(), NotionParent.page(pageId), title, body);
            for (Section s : sections) {
                if (s.body() == null || s.body().isBlank()) continue;
                notion.createPage(conn.secret(), NotionParent.page(page.id()), s.title(), s.body());
            }
            return page.url();
        } catch (DocClientException e) {
            throw ApiException.badRequest("Notion refused the page: " + e.getMessage());
        }
    }
}
