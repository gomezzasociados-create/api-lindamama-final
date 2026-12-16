package com.gomezsystems.minierp.livi.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.PromoMediaItem;
import com.gomezsystems.minierp.livi.model.SpaCatalogItem;
import com.gomezsystems.minierp.model.Tratamiento;
import com.gomezsystems.minierp.repository.TratamientoRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class SpaCatalogSyncService {

    private static final Logger log = LoggerFactory.getLogger(SpaCatalogSyncService.class);

    private static final Set<String> STOP_WORDS = Set.of(
            "para", "como", "cual", "cuanto", "cuesta", "vale", "tienen", "hacen",
            "quiero", "busco", "info", "informacion", "sobre", "tratamiento", "tratamientos",
            "pack", "packs", "sesion", "sesiones", "linda", "mama", "spa", "hola", "livi",
            "donde", "esta", "unos", "unas", "este", "algo", "bueno"
    );

    private final String catalogUrl;
    private final String defaultPublicBaseUrl;
    private volatile String publicBaseUrl;
    private final Path cacheFile;
    private final ObjectMapper mapper;
    private final HttpClient httpClient;
    private final CopyOnWriteArrayList<SpaCatalogItem> catalog = new CopyOnWriteArrayList<>();

    @Autowired(required = false)
    private TratamientoRepository tratamientoRepository;

    public SpaCatalogSyncService(
            ObjectMapper mapper,
            @Value("${robot.spa-catalog-url:https://app.xn--lindamamspa-r7a.com/catalogo}") String catalogUrl,
            @Value("${robot.public-base-url:https://app.xn--lindamamspa-r7a.com}") String defaultPublicBaseUrl,
            @Value("${robot.media-dir:uploads/livi-media}") String mediaDir
    ) {
        this.mapper = mapper;
        this.catalogUrl = catalogUrl;
        this.defaultPublicBaseUrl = stripTrailingSlash(defaultPublicBaseUrl);
        this.publicBaseUrl = this.defaultPublicBaseUrl;
        this.cacheFile = Paths.get(mediaDir).toAbsolutePath().normalize().resolve("spa-catalog-cache.json");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public void updatePublicBaseUrl(String baseUrl) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            this.publicBaseUrl = stripTrailingSlash(baseUrl);
        }
    }

    public String getPublicBaseUrl() {
        return (publicBaseUrl != null && !publicBaseUrl.isBlank()) ? publicBaseUrl : defaultPublicBaseUrl;
    }

    public String buildPaymentQrUrl(String tratamientoId, String baseUrl) {
        String base = (baseUrl != null && !baseUrl.isBlank()) ? stripTrailingSlash(baseUrl) : getPublicBaseUrl();
        if (tratamientoId == null || tratamientoId.isBlank()) {
            return base + "/catalogo";
        }
        String numericId = tratamientoId.replaceAll("[^0-9]", "");
        if (numericId.isEmpty()) {
            return base + "/catalogo";
        }
        return base + "/api/pagos/qr/" + numericId;
    }

    @PostConstruct
    public void init() {
        loadCacheQuietly();
        Thread t = new Thread(this::syncFromEasyPanel, "livi-catalog-sync");
        t.setDaemon(true);
        t.start();
    }

    public List<SpaCatalogItem> getCatalog() {
        if (tratamientoRepository != null) {
            syncFromEasyPanel();
        }
        return new ArrayList<>(catalog);
    }

    public List<PromoMediaItem> getLivePromoItems(String baseUrl) {
        if (baseUrl != null && !baseUrl.isBlank()) {
            updatePublicBaseUrl(baseUrl);
        }
        List<SpaCatalogItem> items = getCatalog();
        List<PromoMediaItem> promos = new ArrayList<>();
        for (SpaCatalogItem item : items) {
            if (item.nombre() == null || item.nombre().isBlank() || item.precio() <= 0) {
                continue;
            }
            promos.add(toPromoMediaItem(item, getPublicBaseUrl()));
        }
        return promos;
    }

    public int syncFromEasyPanel() {
        if (tratamientoRepository != null) {
            try {
                List<Tratamiento> dbItems = new ArrayList<>(tratamientoRepository.findAll());
                if (!dbItems.isEmpty()) {
                    // Ordenar: promociones activas primero, luego por ID ascendente
                    dbItems.sort((a, b) -> {
                        boolean pa = a.isPromoActiva();
                        boolean pb = b.isPromoActiva();
                        if (pa != pb) return pa ? -1 : 1;
                        Long ia = a.getId() != null ? a.getId() : Long.MAX_VALUE;
                        Long ib = b.getId() != null ? b.getId() : Long.MAX_VALUE;
                        return ia.compareTo(ib);
                    });

                    List<SpaCatalogItem> mapped = new ArrayList<>();
                    for (Tratamiento t : dbItems) {
                        String nombre = t.getNombre() != null ? t.getNombre().trim() : "";
                        if (nombre.isEmpty()) continue;

                        boolean promoActiva = t.isPromoActiva();
                        int precioFinal = (promoActiva && t.getPrecioPromo() != null && t.getPrecioPromo() > 0)
                                ? t.getPrecioPromo()
                                : (t.getPrecio() != null ? t.getPrecio() : 0);

                        String img = t.getImagen() != null ? t.getImagen().replaceAll("[\\u200B-\\u200D\\uFEFF\\s]", "") : "";
                        if (!img.isEmpty() && !img.startsWith("http") && !img.startsWith("/")) {
                            img = "/uploads/" + img;
                        }
                        if (img.isEmpty()) {
                            img = "/logo-spa.png";
                        }

                        String desc = t.getDescripcion() != null ? t.getDescripcion().trim() : "";
                        String idStr = t.getId() != null ? String.valueOf(t.getId()) : "";
                        String qr = buildPaymentQrUrl(idStr, getPublicBaseUrl());

                        mapped.add(new SpaCatalogItem(
                                idStr,
                                nombre,
                                precioFinal,
                                promoActiva,
                                img,
                                desc,
                                qr
                        ));
                    }
                    catalog.clear();
                    catalog.addAll(mapped);
                    saveCacheQuietly();
                    log.info("Sincronizados {} tratamientos reales directo desde PostgreSQL/JPA del spa", mapped.size());
                    return catalog.size();
                }
            } catch (Exception ex) {
                log.warn("No se pudo leer TratamientoRepository directamente ({}), usando respaldo.", ex.getMessage());
            }
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(catalogUrl))
                    .header("User-Agent", "LIVI-Totem-Sync/1.0")
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();

            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() != 200 || resp.body() == null || resp.body().isBlank()) {
                log.warn("EasyPanel catalogo devolvio HTTP {}", resp.statusCode());
                return catalog.size();
            }

            List<SpaCatalogItem> parsed = parseCatalogHtml(resp.body());
            if (!parsed.isEmpty()) {
                catalog.clear();
                catalog.addAll(parsed);
                saveCacheQuietly();
                log.info("Sincronizados {} tratamientos actualizados desde EasyPanel ({})", parsed.size(), catalogUrl);
            }
            return catalog.size();
        } catch (Exception ex) {
            log.warn("No se pudo sincronizar EasyPanel ({}), usando cache local de {} tratamientos.", ex.getMessage(), catalog.size());
            return catalog.size();
        }
    }

    private List<SpaCatalogItem> parseCatalogHtml(String html) {
        Map<String, SpaCatalogItem> unique = new LinkedHashMap<>();

        // Cada tarjeta en tratamientos.html tiene: data-id="..." data-nombre="..." data-precio="..."
        Pattern cardStartPattern = Pattern.compile(
                "<div\\s+class=\"card-servicio[^\"]*\"[^>]*data-id=\"([^\"]*)\"[^>]*data-nombre=\"([^\"]*)\"[^>]*data-precio=\"([^\"]*)\"[^>]*>",
                Pattern.CASE_INSENSITIVE | Pattern.DOTALL
        );

        Matcher m = cardStartPattern.matcher(html);
        List<int[]> spans = new ArrayList<>();
        List<String[]> attrs = new ArrayList<>();
        while (m.find()) {
            spans.add(new int[]{m.start(), m.end()});
            attrs.add(new String[]{decodeHtml(m.group(1)), decodeHtml(m.group(2)), decodeHtml(m.group(3))});
        }

        for (int i = 0; i < spans.size(); i++) {
            int start = spans.get(i)[1];
            int end = (i + 1 < spans.size()) ? spans.get(i + 1)[0] : Math.min(html.length(), start + 4500);
            String block = html.substring(start, Math.min(html.length(), Math.min(end, start + 4500)));

            String id = attrs.get(i)[0].trim();
            String nombre = attrs.get(i)[1].trim();
            int precio = parseIntSafe(attrs.get(i)[2]);
            boolean promo = block.contains("precio-tachado") || block.contains("OFERTA") || block.contains("PROMO");

            String img = extractFirstGroup(block, "<img[^>]*src=\"([^\"]+)\"[^>]*class=\"img-servicio\"");
            if (img.isEmpty()) {
                img = extractFirstGroup(block, "<img[^>]*class=\"img-servicio\"[^>]*src=\"([^\"]+)\"");
            }
            // Limpiar caracteres invisibles (ej. zero-width space \u200B en URLs de Cloudinary)
            img = img.replaceAll("[\\u200B-\\u200D\\uFEFF\\s]", "");
            if (!img.isEmpty() && img.startsWith("/")) {
                img = "https://app.xn--lindamamspa-r7a.com" + img;
            }

            String descRaw = extractFirstGroup(block, "<div[^>]*class=\"card-description-collapse[^\"]*\"[^>]*>(.*?)</div>");
            String desc = cleanText(decodeHtml(descRaw.replaceAll("<[^>]+>", " ")));

            if (!nombre.isEmpty() && !unique.containsKey(nombre.toLowerCase(Locale.ROOT))) {
                String itemId = id.isEmpty() ? "spa-" + i : id;
                String qr = buildPaymentQrUrl(itemId, getPublicBaseUrl());
                unique.put(nombre.toLowerCase(Locale.ROOT), new SpaCatalogItem(
                        itemId,
                        nombre,
                        precio,
                        promo,
                        img.isEmpty() ? "/logo-spa.png" : img,
                        desc,
                        qr
                ));
            }
        }
        return new ArrayList<>(unique.values());
    }

    public Optional<SpaCatalogItem> findBestMatch(String query) {
        if (query == null || query.isBlank() || catalog.isEmpty()) {
            return Optional.empty();
        }
        String normQuery = normalize(query);
        String[] tokens = normQuery.split("\\s+");

        SpaCatalogItem best = null;
        int bestScore = 0;

        for (SpaCatalogItem item : catalog) {
            String normName = normalize(item.nombre());
            String normDesc = normalize(item.descripcion());
            int score = 0;

            for (String token : tokens) {
                if (token.length() < 4 || STOP_WORDS.contains(token)) continue;
                String stem = token.length() > 5 ? token.substring(0, token.length() - 1) : token;
                if (normName.contains(stem)) {
                    score += 10;
                } else if (normDesc.contains(stem)) {
                    score += 3;
                }
            }

            // Sinonimos comunes en consultas de voz
            if ((normQuery.contains("espalda") || normQuery.contains("cuello") || normQuery.contains("contractura"))
                    && normName.contains("dorsal")) {
                score += 12;
            }
            if ((normQuery.contains("drenaje") || normQuery.contains("cirugia") || normQuery.contains("lipo") || normQuery.contains("post"))
                    && (normName.contains("post") || normName.contains("quirurg"))) {
                score += 12;
            }
            if ((normQuery.contains("ojera") || normQuery.contains("parpado") || normQuery.contains("papada"))
                    && (normName.contains("ojera") || normName.contains("carboxi"))) {
                score += 12;
            }
            if ((normQuery.contains("reductiv") || normQuery.contains("abdomen") || normQuery.contains("bajar") || normQuery.contains("molde"))
                    && (normName.contains("7t") || normName.contains("reductiv") || normName.contains("molde"))) {
                score += 12;
            }
            if ((normQuery.contains("limpieza") || normQuery.contains("puntos negros") || normQuery.contains("acne"))
                    && normName.contains("limpieza")) {
                score += 12;
            }
            if ((normQuery.contains("gluteo") || normQuery.contains("cola") || normQuery.contains("levant"))
                    && normName.contains("gluteo")) {
                score += 12;
            }
            if ((normQuery.contains("pies") || normQuery.contains("piernas"))
                    && normName.contains("reflexolog")) {
                score += 12;
            }
            if ((normQuery.contains("relaja") || normQuery.contains("estres") || normQuery.contains("cuerpo completo"))
                    && (normName.contains("relaj") || normName.contains("mixto"))) {
                score += 10;
            }

            if (score > bestScore) {
                bestScore = score;
                best = item;
            }
        }

        return bestScore >= 8 ? Optional.of(best) : Optional.empty();
    }

    public PromoMediaItem toPromoMediaItem(SpaCatalogItem item) {
        return toPromoMediaItem(item, getPublicBaseUrl());
    }

    public PromoMediaItem toPromoMediaItem(SpaCatalogItem item, String baseUrl) {
        String title;
        if (item.precio() > 0) {
            String formattedPrice = String.format("$%,d", item.precio()).replace(',', '.');
            title = item.enPromocion()
                    ? item.nombre() + " — " + formattedPrice + " PROMO"
                    : item.nombre() + " — " + formattedPrice;
        } else {
            title = item.nombre();
        }
        String speech = buildTvSpotSpeech(item);
        String mediaUrl = (item.imagen() != null && !item.imagen().isBlank()) ? item.imagen() : "/logo-spa.png";
        String qr = buildPaymentQrUrl(item.id(), baseUrl);
        return new PromoMediaItem(
                "spa-catalog-" + item.id(),
                title,
                "LINDA_MAMA_SPA",
                "IMAGE",
                mediaUrl,
                speech,
                item.enPromocion() ? Emotion.SURPRISED : Emotion.LOVE_IT,
                16,
                true,
                qr
        );
    }

    public String buildTvSpotSpeech(SpaCatalogItem item) {
        String priceStr = item.precio() > 0
                ? " por solo " + String.format("%,d", item.precio()).replace(',', '.') + " pesos"
                : "";
        String promoTag = item.enPromocion() ? " en promoción especial" : "";
        String benefit = summarizeForCard(item.descripcion());
        if (benefit.length() > 140) {
            benefit = benefit.substring(0, 137) + "...";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Descubre ").append(item.nombre()).append(promoTag).append(priceStr).append(" en Linda Mamá Spa. ");
        if (!benefit.isEmpty()) {
            sb.append(benefit).append(" ");
        }
        sb.append("Escanea el código QR en pantalla para pagar directo con Mercado Pago y asegurar tu cupo hoy.");
        return sb.toString();
    }

    public String buildLiveCatalogPromptSection() {
        if (catalog.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n=== CATÁLOGO ACTUALIZADO EN VIVO (LINDA MAMÁ SPA - EASYPANEL) ===\n");
        for (SpaCatalogItem item : catalog) {
            sb.append("- ").append(item.nombre());
            if (item.precio() > 0) {
                sb.append(" ($").append(String.format("%,d", item.precio()).replace(',', '.')).append(" CLP");
                if (item.enPromocion()) sb.append(" EN PROMOCIÓN");
                sb.append(")");
            }
            String snippet = summarizeForCard(item.descripcion());
            if (!snippet.isEmpty()) {
                sb.append(": ").append(snippet);
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    public String buildSpokenPitch(SpaCatalogItem item) {
        String priceStr = item.precio() > 0
                ? " a solo " + String.format("%,d", item.precio()).replace(',', '.') + " pesos"
                : "";
        String promoTag = item.enPromocion() ? " que está en promoción especial" : "";
        String benefit = summarizeForCard(item.descripcion());
        if (benefit.length() > 130) {
            benefit = benefit.substring(0, 127) + "...";
        }
        return "Aquí tienes en pantalla nuestro " + item.nombre() + promoTag + priceStr + ". "
                + (benefit.isEmpty() ? "Incluye atención personalizada en Linda Mamá Spa. " : benefit + " ")
                + "Escanea el código QR a mi lado para pagar directo con Mercado Pago ahora mismo.";
    }

    private static String stripTrailingSlash(String url) {
        if (url == null) return "";
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String summarizeForCard(String desc) {
        if (desc == null || desc.isBlank()) return "";
        String clean = desc.replaceAll("[•▪▶★✨🔥🍑🌿💆‍♀️📲💲]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return clean.length() > 380 ? clean.substring(0, 377) + "..." : clean;
    }

    private static String extractFirstGroup(String text, String regex) {
        Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    private static int parseIntSafe(String val) {
        if (val == null) return 0;
        String digits = val.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return 0;
        try {
            return (int) Math.round(Double.parseDouble(val.replace(",", ".")));
        } catch (Exception e) {
            try {
                return Integer.parseInt(digits);
            } catch (Exception ex) {
                return 0;
            }
        }
    }

    private static String cleanText(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    private static String decodeHtml(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
    }

    private static String normalize(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        return Normalizer.normalize(lower, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private void loadCacheQuietly() {
        try {
            if (Files.exists(cacheFile)) {
                List<SpaCatalogItem> cached = mapper.readValue(cacheFile.toFile(), new TypeReference<>() {});
                if (cached != null) catalog.addAll(cached);
            }
        } catch (Exception ignored) {
        }
    }

    private synchronized void saveCacheQuietly() {
        try {
            Files.createDirectories(cacheFile.getParent());
            mapper.writerWithDefaultPrettyPrinter().writeValue(cacheFile.toFile(), catalog);
        } catch (Exception ignored) {
        }
    }
}
