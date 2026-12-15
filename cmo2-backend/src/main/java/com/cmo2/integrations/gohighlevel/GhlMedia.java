package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.exceptions.ApiException;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Files in a customer's GHL media library (logos, landing pages, blog images). Live connections
 * upload through {@link GhlEmail#uploadMedia}; demo connections get a simulated link, so the
 * screens work end to end. File types are always checked by content, never by name.
 */
@Service
public class GhlMedia {

    public static final String PDF = "application/pdf";
    public static final String PNG = "image/png";
    public static final String JPEG = "image/jpeg";
    public static final String WEBP = "image/webp";

    private final PlatformConnectionRepository connections;
    private final ConnectionService connectionService;
    private final GoHighLevelConnector ghl;
    private final GhlEmail ghlEmail;

    public GhlMedia(PlatformConnectionRepository connections, ConnectionService connectionService,
                    GoHighLevelConnector ghl, GhlEmail ghlEmail) {
        this.connections = connections;
        this.connectionService = connectionService;
        this.ghl = ghl;
        this.ghlEmail = ghlEmail;
    }

    /** True when this customer's GHL connection reaches a real sub-account. */
    public boolean live(Long companyId) {
        PlatformConnection conn = connections.findFirstByCompanyIdAndPlatform(companyId, Platform.GOHIGHLEVEL)
                .orElseThrow(() -> ApiException.badRequest("This customer has no GoHighLevel connection"));
        return ghl.isLive(connectionService.credentials(conn));
    }

    /** Uploads the file and returns its https link. */
    public String upload(Long companyId, String fileName, String mimeType, byte[] bytes) {
        if (live(companyId)) return ghlEmail.uploadMedia(companyId, fileName, mimeType, bytes);
        return "https://demo.cmo2.invalid/media/" + UUID.randomUUID() + "/" + fileName.replaceAll("[^A-Za-z0-9._-]", "-");
    }

    /** The file's real type from its first bytes (PDF, PNG, JPEG or WebP), or null. */
    public static String sniff(byte[] b) {
        if (b == null) return null;
        if (b.length >= 5 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F' && b[4] == '-') return PDF;
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return PNG;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return JPEG;
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return WEBP;
        return null;
    }

    /** A safe file name with the extension of {@code mime}. */
    public static String fileName(String original, String mime, String fallback) {
        String ext = switch (mime) {
            case PDF -> ".pdf";
            case PNG -> ".png";
            case WEBP -> ".webp";
            default -> ".jpg";
        };
        String base = original == null ? "" : original.replaceAll(".*[/\\\\]", "");
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[^A-Za-z0-9 ._-]", "").strip();
        if (base.isEmpty()) base = fallback;
        return (base.length() <= 120 ? base : base.substring(0, 120)) + ext;
    }
}
