package com.cmo2.docs.service;

import com.cmo2.docs.client.NotionClient;
import com.cmo2.docs.client.NotionClient.NotionPage;
import com.cmo2.docs.client.NotionClient.NotionParent;
import com.cmo2.docs.domain.CompanyDocTargets;
import com.cmo2.docs.domain.DocProvider;
import com.cmo2.shared.exceptions.ApiException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotionAvatarExportTest {

    final DocConnectionService connections = mock(DocConnectionService.class);
    final DocTargetService targets = mock(DocTargetService.class);
    final NotionClient notion = mock(NotionClient.class);
    final NotionAvatarExport export = new NotionAvatarExport(connections, targets, notion);

    @Test
    void theAvatarGoesUnderTheCustomersPageWithOneSubPagePerStep() {
        when(connections.resolve(7L, DocProvider.NOTION)).thenReturn(Optional.of(
                new DocConnectionService.Resolved(DocProvider.NOTION, "secret", Map.of("rootId", "root"))));
        CompanyDocTargets t = new CompanyDocTargets();
        t.setNotionPageId("customerpage");
        when(targets.find(7L, 3L)).thenReturn(Optional.of(t));
        when(notion.createPage(eq("secret"), any(), any(), any())).thenReturn(new NotionPage("avatarpage", "https://notion.so/avatar"));

        String url = export.export(7L, 3L, "Avatar · Careful Chris", "- **Core desire:** Health",
                List.of(new NotionAvatarExport.Section("1 · Customer avatar", "text"),
                        new NotionAvatarExport.Section("2 · What the market is thinking", "more"),
                        new NotionAvatarExport.Section("3 · Empty", " ")));

        assertThat(url).isEqualTo("https://notion.so/avatar");
        verify(notion).createPage("secret", NotionParent.page("customerpage"), "Avatar · Careful Chris", "- **Core desire:** Health");
        verify(notion, times(2)).createPage(eq("secret"), eq(NotionParent.page("avatarpage")), any(), any());
    }

    @Test
    void withoutNotionOrACustomerPageItSaysWhatToSetUp() {
        when(connections.resolve(7L, DocProvider.NOTION)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> export.export(7L, 3L, "t", "b", List.of()))
                .isInstanceOf(ApiException.class).hasMessageContaining("Connect Notion");

        when(connections.resolve(7L, DocProvider.NOTION)).thenReturn(Optional.of(
                new DocConnectionService.Resolved(DocProvider.NOTION, "secret", Map.of())));
        when(targets.find(7L, 3L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> export.export(7L, 3L, "t", "b", List.of()))
                .isInstanceOf(ApiException.class).hasMessageContaining("no Notion page");
    }
}
