package com.gomezsystems.minierp.livi.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.PromoMediaItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class PromoMediaService {

    private static final Logger log = LoggerFactory.getLogger(PromoMediaService.class);

    private final Path storageDir;
    private final Path playlistFile;
    private final ObjectMapper mapper;
    private final CopyOnWriteArrayList<PromoMediaItem> playlist = new CopyOnWriteArrayList<>();
    private final AtomicBoolean autoPromoMode = new AtomicBoolean(false);

    public PromoMediaService(
            ObjectMapper mapper,
            @Value("${robot.media-dir:uploads/livi-media}") String mediaDir
    ) {
        this.mapper = mapper;
        this.storageDir = Paths.get(mediaDir).toAbsolutePath().normalize();
        this.playlistFile = this.storageDir.resolve("playlist.json");
        initStorageAndDefaults();
    }

    private void initStorageAndDefaults() {
        try {
            Files.createDirectories(storageDir);
            if (Files.exists(playlistFile)) {
                List<PromoMediaItem> loaded = mapper.readValue(
                        playlistFile.toFile(),
                        new TypeReference<List<PromoMediaItem>>() {}
                );
                if (loaded != null && !loaded.isEmpty()) {
                    playlist.addAll(loaded);
                    return;
                }
            }
        } catch (Exception ex) {
            log.warn("No se pudo leer playlist.json previo ({}), cargando catalogo inicial.", ex.getMessage());
        }

        // Catalogo inicial con imagenes reales de los repositorios RAICES y LINDA MAMA SPA
        playlist.addAll(List.of(
                new PromoMediaItem(
                        "raices-green-detox",
                        "Green Detox 500 ml — $5.000",
                        "RAICES",
                        "IMAGE",
                        "https://storage.googleapis.com/glide-prod.appspot.com/uploads-v2/vfleIZ0C3qCqps6UZvJi/pub/XhijMbEh1XqgPLr7zRhs.jpg",
                        "En Raíces preparamos Green Detox prensado en frío con espinaca, piña, apio y stevia natural por cinco mil pesos. ¡Cero azúcar y energía limpia al instante!",
                        Emotion.HAPPY,
                        14,
                        true,
                        buildDefaultWhatsAppQr("RAICES", "Green Detox 500 ml ($5.000)")
                ),
                new PromoMediaItem(
                        "spa-masaje-mixto",
                        "Ritual Terapéutico Mixto 60 min — $27.990",
                        "LINDA_MAMA_SPA",
                        "IMAGE",
                        "https://storage.googleapis.com/glide-prod.appspot.com/uploads-v2/QuDOKnDBzmKQNpQbJS5y/pub/EZBeVVb12aa3SN1M35vS.jpeg",
                        "¿Necesitas desconectarte? En Linda Mamá Spa el Ritual Mixto de cuerpo completo con piedras calientes y batidetox de Raíces vale veintisiete mil novecientos noventa pesos.",
                        Emotion.LOVE_IT,
                        15,
                        true,
                        buildDefaultWhatsAppQr("LINDA_MAMA_SPA", "Ritual Terapéutico Mixto 60 min ($27.990)")
                ),
                new PromoMediaItem(
                        "raices-pitahaya",
                        "Pitahaya Dragón Imperial — $5.990",
                        "RAICES",
                        "IMAGE",
                        "https://images.unsplash.com/photo-1527325678964-54921661f888?auto=format&fit=crop&w=800&q=80",
                        "Prueba nuestro exótico Pitahaya Dragón Imperial con açai del Amazonas y camu camu por cinco mil novecientos noventa pesos. ¡Puro poder antioxidante!",
                        Emotion.SURPRISED,
                        14,
                        true,
                        buildDefaultWhatsAppQr("RAICES", "Pitahaya Dragón Imperial ($5.990)")
                ),
                new PromoMediaItem(
                        "spa-post-quirurgico",
                        "Masajes Post-Quirúrgico — Pack 10 $199.990",
                        "LINDA_MAMA_SPA",
                        "IMAGE",
                        "https://storage.googleapis.com/glide-prod.appspot.com/uploads-v2/QuDOKnDBzmKQNpQbJS5y/pub/Ac9hJz6vtg1x3tvnYEJF.jpeg",
                        "En Linda Mamá Spa, calle 21 de Mayo 840, aceleramos tu recuperación con drenaje linfático post-quirúrgico, ultrasonido y batido desinflamante de Raíces incluido.",
                        Emotion.HAPPY,
                        15,
                        true,
                        buildDefaultWhatsAppQr("LINDA_MAMA_SPA", "Masaje Post-Quirúrgico / Pack 10 ($199.990)")
                ),
                new PromoMediaItem(
                        "raices-pulpas-pack",
                        "Pack Pulpas Detox Semana — $25.000",
                        "RAICES",
                        "IMAGE",
                        "https://storage.googleapis.com/glide-prod.appspot.com/uploads-v2/AbxpIdqJveajud3o919w/pub/4lg7wIH6tZwDfMgC6oSg.png",
                        "Lleva tu Pack de Pulpas Raíces por veinticinco mil pesos para preparar tus batidos funcionales en casa toda la semana sin perder nutrientes.",
                        Emotion.HAPPY,
                        14,
                        true,
                        buildDefaultWhatsAppQr("RAICES", "Pack Pulpas Detox Semana ($25.000)")
                ),
                new PromoMediaItem(
                        "spa-gluteos",
                        "Levanta y Reafirma Glúteos — $11.990",
                        "LINDA_MAMA_SPA",
                        "IMAGE",
                        "https://storage.googleapis.com/glide-prod.appspot.com/uploads-v2/QuDOKnDBzmKQNpQbJS5y/pub/XP8Kp8NvmiEGJPwFU9Jn.jpeg",
                        "Conoce el Ritual Levanta y Reafirma Glúteos del Método Crys 7T desde once mil novecientos noventa pesos la sesión, ¡con asesoría y batidetox incluido!",
                        Emotion.KISS,
                        14,
                        true,
                        buildDefaultWhatsAppQr("LINDA_MAMA_SPA", "Ritual Levanta y Reafirma Glúteos ($11.990)")
                )
        ));
        savePlaylistQuietly();
    }

    public List<PromoMediaItem> getAll() {
        return new ArrayList<>(playlist);
    }

    public Optional<PromoMediaItem> findById(String id) {
        return playlist.stream().filter(i -> i.id().equals(id)).findFirst();
    }

    public Optional<PromoMediaItem> findBestMatch(String query) {
        if (query == null || query.isBlank()) return Optional.empty();
        String q = java.text.Normalizer.normalize(query.toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        for (PromoMediaItem item : playlist) {
            String titleNorm = java.text.Normalizer.normalize(item.title().toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "");
            for (String token : q.split("\\s+")) {
                if (token.length() >= 4 && titleNorm.contains(token)) {
                    return Optional.of(item);
                }
            }
        }
        return Optional.empty();
    }

    public boolean isAutoPromoMode() {
        return autoPromoMode.get();
    }

    public void setAutoPromoMode(boolean enabled) {
        autoPromoMode.set(enabled);
    }

    public PromoMediaItem saveUploadedMedia(
            MultipartFile file,
            String title,
            String business,
            String speechText,
            Emotion emotion,
            int durationSeconds,
            String qrUrl
    ) throws IOException {
        Files.createDirectories(storageDir);
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "media";
        String ext = "";
        int dot = original.lastIndexOf('.');
        if (dot >= 0) {
            ext = original.substring(dot).toLowerCase();
        }
        String safeFileName = UUID.randomUUID().toString().substring(0, 10) + ext;
        Path target = storageDir.resolve(safeFileName).normalize();
        Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);

        String contentType = file.getContentType() != null ? file.getContentType().toLowerCase() : "";
        boolean isVideo = contentType.startsWith("video/")
                || ext.equals(".mp4") || ext.equals(".webm") || ext.equals(".mov") || ext.equals(".m4v");

        String cleanTitle = (title == null || title.isBlank()) ? original : title.trim();
        String cleanBusiness = (business == null || business.isBlank()) ? "RAICES" : business.trim().toUpperCase();
        String finalQr = (qrUrl != null && !qrUrl.isBlank())
                ? qrUrl.trim()
                : buildDefaultWhatsAppQr(cleanBusiness, cleanTitle);

        PromoMediaItem item = new PromoMediaItem(
                "custom-" + UUID.randomUUID().toString().substring(0, 8),
                cleanTitle,
                cleanBusiness,
                isVideo ? "VIDEO" : "IMAGE",
                "/api/media/files/" + safeFileName,
                (speechText == null || speechText.isBlank())
                        ? "Mira lo nuevo que tenemos para ti hoy en Raíces y Linda Mamá Spa."
                        : speechText.trim(),
                emotion != null ? emotion : Emotion.HAPPY,
                Math.max(6, Math.min(90, durationSeconds)),
                true,
                finalQr
        );

        playlist.add(0, item);
        savePlaylistQuietly();
        return item;
    }

    private static String buildDefaultWhatsAppQr(String business, String title) {
        String brand = "LINDA_MAMA_SPA".equalsIgnoreCase(business) ? "Linda Mamá Spa" : "Raíces";
        String msg = "Hola " + brand + ", vengo desde LIVI y quiero consultar o agendar: " + title;
        return "https://wa.me/56953976456?text=" + URLEncoder.encode(msg, StandardCharsets.UTF_8);
    }

    public Optional<PromoMediaItem> toggleActive(String id) {
        for (int i = 0; i < playlist.size(); i++) {
            PromoMediaItem curr = playlist.get(i);
            if (curr.id().equals(id)) {
                PromoMediaItem updated = curr.withActive(!curr.active());
                playlist.set(i, updated);
                savePlaylistQuietly();
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    public boolean deleteById(String id) {
        Optional<PromoMediaItem> found = findById(id);
        if (found.isEmpty()) return false;
        PromoMediaItem item = found.get();
        playlist.removeIf(p -> p.id().equals(id));
        if (item.mediaUrl() != null && item.mediaUrl().startsWith("/api/media/files/")) {
            String fname = item.mediaUrl().substring("/api/media/files/".length());
            try {
                Files.deleteIfExists(storageDir.resolve(fname).normalize());
            } catch (IOException ignored) {
            }
        }
        savePlaylistQuietly();
        return true;
    }

    public Path resolveMediaFile(String filename) {
        return storageDir.resolve(Paths.get(filename).getFileName().toString()).normalize();
    }

    private synchronized void savePlaylistQuietly() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(playlistFile.toFile(), playlist);
        } catch (IOException ex) {
            log.warn("Error guardando playlist.json: {}", ex.getMessage());
        }
    }
}
