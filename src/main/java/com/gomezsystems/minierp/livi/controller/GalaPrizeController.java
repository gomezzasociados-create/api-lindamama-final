package com.gomezsystems.minierp.livi.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.GalaPrizeClaimRequest;
import com.gomezsystems.minierp.livi.model.GalaPrizeClaimResponse;
import com.gomezsystems.minierp.livi.service.EvolutionApiService;
import com.gomezsystems.minierp.model.GalaLead;
import com.gomezsystems.minierp.repository.GalaLeadRepository;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

@RestController
@RequestMapping("/api/gala")
public class GalaPrizeController {

    private static final Path LEADS_FILE = Path.of("uploads", "gala-leads.json");
    private static final Path LEGACY_LEADS_FILE = Path.of("gala-leads.json");

    private final EvolutionApiService evolutionApi;
    private final SimpMessagingTemplate broker;
    private final ObjectMapper objectMapper;
    private final List<GalaPrizeClaimResponse> claims = new CopyOnWriteArrayList<>();
    private final Map<String, byte[]> photos = new ConcurrentHashMap<>();

    @Autowired(required = false)
    private GalaLeadRepository galaLeadRepository;

    public GalaPrizeController(
            EvolutionApiService evolutionApi,
            SimpMessagingTemplate broker,
            ObjectMapper objectMapper
    ) {
        this.evolutionApi = evolutionApi;
        this.broker = broker;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initLeadsPersistence() {
        loadClaimsFromDiskFile(LEGACY_LEADS_FILE);
        loadClaimsFromDiskFile(LEADS_FILE);
        if (galaLeadRepository != null) {
            try {
                // Migrar leads previos de disco a PostgreSQL sin duplicar
                for (GalaPrizeClaimResponse c : claims) {
                    if (c.claimId() != null && !c.claimId().isBlank() && !galaLeadRepository.existsByClaimId(c.claimId())) {
                        galaLeadRepository.save(new GalaLead(
                                c.claimId(),
                                c.fullName() != null ? c.fullName() : "",
                                c.whatsapp() != null ? c.whatsapp() : "",
                                c.giftOption() != null ? c.giftOption() : "",
                                c.whatsappSent(),
                                c.createdAt()
                        ));
                    }
                }
                refreshMemoryFromDb();
            } catch (Exception ignored) {
            }
        }
    }

    private void loadClaimsFromDiskFile(Path file) {
        try {
            if (Files.exists(file)) {
                List<GalaPrizeClaimResponse> loaded = objectMapper.readValue(
                        file.toFile(),
                        new TypeReference<List<GalaPrizeClaimResponse>>() {}
                );
                if (loaded != null) {
                    for (GalaPrizeClaimResponse item : loaded) {
                        if (claims.stream().noneMatch(e -> e.claimId() != null && e.claimId().equals(item.claimId()))) {
                            claims.add(item);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void refreshMemoryFromDb() {
        if (galaLeadRepository == null) return;
        List<GalaLead> rows = galaLeadRepository.findAllByOrderByCreatedAtDesc();
        claims.clear();
        for (GalaLead row : rows) {
            claims.add(toDto(row));
        }
    }

    private static GalaPrizeClaimResponse toDto(GalaLead row) {
        return new GalaPrizeClaimResponse(
                true,
                "",
                row.isWhatsappSent(),
                row.getClaimId(),
                row.getFullName(),
                row.getWhatsapp() != null ? row.getWhatsapp() : "",
                row.getGiftOption(),
                row.getCreatedAt()
        );
    }

    private void persistLead(GalaPrizeClaimResponse result) {
        if (galaLeadRepository != null) {
            try {
                if (!galaLeadRepository.existsByClaimId(result.claimId())) {
                    galaLeadRepository.save(new GalaLead(
                            result.claimId(),
                            result.fullName(),
                            result.whatsapp(),
                            result.giftOption(),
                            result.whatsappSent(),
                            result.createdAt()
                    ));
                }
            } catch (Exception ignored) {
            }
        }
        claims.add(0, result);
        saveClaimsToDisk();
    }

    private synchronized void saveClaimsToDisk() {
        try {
            if (LEADS_FILE.getParent() != null) {
                Files.createDirectories(LEADS_FILE.getParent());
            }
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(LEADS_FILE.toFile(), claims);
        } catch (Exception ignored) {
        }
    }

    @PostMapping("/claim-prize")
    public ResponseEntity<GalaPrizeClaimResponse> claimPrize(@RequestBody GalaPrizeClaimRequest req) {
        if (req == null || req.fullName() == null || req.fullName().isBlank()
                || req.whatsapp() == null || req.whatsapp().isBlank()) {
            return ResponseEntity.badRequest().body(
                    new GalaPrizeClaimResponse(
                            false,
                            "Por favor ingresa tu nombre completo y WhatsApp.",
                            false,
                            "",
                            "",
                            "",
                            "",
                            System.currentTimeMillis()
                    )
            );
        }

        String gift = (req.giftOption() == null || req.giftOption().isBlank())
                ? "50% de Descuento en cualquier tratamiento"
                : req.giftOption().trim();

        boolean sent = evolutionApi.sendPrizeConfirmation(req.fullName().trim(), req.whatsapp().trim(), gift);
        String claimId = UUID.randomUUID().toString().substring(0, 8).toUpperCase();

        GalaPrizeClaimResponse result = new GalaPrizeClaimResponse(
                true,
                sent
                        ? "¡Premio registrado! Revisa tu WhatsApp, nos comunicaremos contigo para que agendes tu hora."
                        : "¡Premio registrado! Nos comunicaremos contigo pronto para que agendes tu hora.",
                sent,
                claimId,
                req.fullName().trim(),
                evolutionApi.normalizePhone(req.whatsapp().trim()),
                gift,
                System.currentTimeMillis()
        );
        persistLead(result);
        broker.convertAndSend("/topic/gala-leads", result);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/confirm-attendance")
    public ResponseEntity<GalaPrizeClaimResponse> confirmAttendance(@RequestBody Map<String, String> req) {
        String rawName = req != null ? req.get("fullName") : null;
        if (rawName == null || rawName.isBlank()) {
            return ResponseEntity.badRequest().body(
                    new GalaPrizeClaimResponse(
                            false,
                            "Por favor ingresa tu nombre para confirmar asistencia.",
                            false,
                            "",
                            "",
                            "",
                            "",
                            System.currentTimeMillis()
                    )
            );
        }

        String claimId = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        GalaPrizeClaimResponse result = new GalaPrizeClaimResponse(
                true,
                "¡Asistencia confirmada! Te esperamos con prendas en colores rojo y dorado.",
                false,
                claimId,
                rawName.trim(),
                "",
                "Confirmación Asistencia (Rojo y Dorado)",
                System.currentTimeMillis()
        );
        persistLead(result);
        broker.convertAndSend("/topic/gala-leads", result);
        return ResponseEntity.ok(result);
    }

    @GetMapping("/leads")
    public List<GalaPrizeClaimResponse> listClaims() {
        if (galaLeadRepository != null) {
            try {
                refreshMemoryFromDb();
            } catch (Exception ignored) {
            }
        }
        return claims;
    }

    @PostMapping("/photo")
    public ResponseEntity<Map<String, String>> uploadSelfie(@RequestBody Map<String, String> payload) {
        String dataUrl = payload != null ? payload.get("imageBase64") : null;
        if (dataUrl == null || dataUrl.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Imagen vacia"));
        }
        String base64Part = dataUrl.contains(",") ? dataUrl.substring(dataUrl.indexOf(',') + 1) : dataUrl;
        byte[] bytes = Base64.getDecoder().decode(base64Part);
        String id = UUID.randomUUID().toString().substring(0, 8).toLowerCase();
        if (photos.size() > 60) {
            photos.clear();
        }
        photos.put(id, bytes);
        return ResponseEntity.ok(Map.of(
                "id", id,
                "url", "/api/gala/photo/" + id
        ));
    }

    @GetMapping(value = "/photo/{id}", produces = "image/png")
    public ResponseEntity<byte[]> getSelfie(@PathVariable("id") String id) {
        byte[] bytes = photos.get(id);
        if (bytes == null) {
            return ResponseEntity.notFound().build();
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"foto-con-livi-" + id + ".png\"")
                .contentType(MediaType.IMAGE_PNG)
                .body(bytes);
    }

    @GetMapping("/host-info")
    public Map<String, String> hostInfo() {
        String ip = detectLanIp();
        return Map.of("lanIp", ip);
    }

    private String detectLanIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces.hasMoreElements()) {
                NetworkInterface iface = ifaces.nextElement();
                if (!iface.isUp() || iface.isLoopback() || iface.isVirtual()) {
                    continue;
                }
                Enumeration<InetAddress> addrs = iface.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress() && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
            return InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ex) {
            return "localhost";
        }
    }
}
