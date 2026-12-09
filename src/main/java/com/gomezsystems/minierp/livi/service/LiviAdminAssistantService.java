package com.gomezsystems.minierp.livi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.RobotCommandMessage;
import com.gomezsystems.minierp.model.*;
import com.gomezsystems.minierp.repository.*;
import com.gomezsystems.minierp.service.ClienteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class LiviAdminAssistantService {

    private static final Logger log = LoggerFactory.getLogger(LiviAdminAssistantService.class);

    private final ObjectMapper mapper;
    private final RestClient http;
    private final SimpMessagingTemplate broker;
    private final SpaCatalogSyncService spaCatalog;
    private final EventMemoryService memory;

    @Autowired private TratamientoRepository tratamientoRepository;
    @Autowired private CitaRepository citaRepository;
    @Autowired private ClienteRepository clienteRepository;
    @Autowired private ClienteService clienteService;
    @Autowired private VentaRepository ventaRepository;
    @Autowired private EgresoRepository egresoRepository;
    @Autowired private SociaRepository sociaRepository;
    @Autowired private CorteZRepository corteZRepository;

    private final String geminiKey;
    private final String geminiModel;
    private final String openaiKey;
    private final String openaiBase;
    private final String openaiModel;

    private final Map<String, PendingAdminAction> pendingActions = new ConcurrentHashMap<>();

    public record PendingAdminAction(String action, Map<String, Object> params, String summary, boolean speakOnTotem, Emotion emotion) {}

    public record AdminLiviResponse(
            String reply,
            String actionExecuted,
            Object data,
            boolean requiresConfirmation,
            String pendingToken,
            String confirmSummary,
            boolean spokenOnTotem
    ) {}

    public LiviAdminAssistantService(
            ObjectMapper mapper,
            SimpMessagingTemplate broker,
            SpaCatalogSyncService spaCatalog,
            EventMemoryService memory,
            @Value("${robot.llm.gemini-api-key:}") String geminiKey,
            @Value("${robot.llm.gemini-model:gemini-2.5-flash}") String geminiModel,
            @Value("${robot.llm.openai-api-key:}") String openaiKey,
            @Value("${robot.llm.openai-base-url:https://api.openai.com/v1}") String openaiBase,
            @Value("${robot.llm.openai-model:gpt-4o-mini}") String openaiModel
    ) {
        this.mapper = mapper;
        this.broker = broker;
        this.spaCatalog = spaCatalog;
        this.memory = memory;
        this.geminiKey = geminiKey == null ? "" : geminiKey.trim();
        this.geminiModel = geminiModel;
        this.openaiKey = openaiKey == null ? "" : openaiKey.trim();
        this.openaiBase = openaiBase.endsWith("/") ? openaiBase.substring(0, openaiBase.length() - 1) : openaiBase;
        this.openaiModel = openaiModel;

        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(5000);
        rf.setReadTimeout(12000);
        this.http = RestClient.builder().requestFactory(rf).build();
    }

    public AdminLiviResponse processAdminInstruction(String instruction, boolean forceSpeakOnTotem, String adminUser) {
        String clean = instruction == null ? "" : instruction.trim();
        if (clean.isEmpty()) {
            return new AdminLiviResponse("Dime qué necesitas hacer o consultar en el spa.", "NONE", null, false, null, null, false);
        }

        try {
            JsonNode plan = callAdminLlm(clean, adminUser);
            if (plan != null) {
                return handlePlannedAction(plan, forceSpeakOnTotem);
            }
        } catch (Exception ex) {
            log.warn("Error en Livi Admin LLM ({}), usando motor local administrativo.", ex.getMessage());
        }
        return handleLocalFallback(clean, forceSpeakOnTotem);
    }

    @Transactional
    public AdminLiviResponse confirmPendingAction(String token) {
        PendingAdminAction pending = pendingActions.remove(token);
        if (pending == null) {
            return new AdminLiviResponse("La acción ya fue ejecutada o expiró.", "EXPIRED", null, false, null, null, false);
        }
        return executeAction(pending.action(), pending.params(), "Acción confirmada y ejecutada: " + pending.summary(), pending.speakOnTotem(), pending.emotion());
    }

    private JsonNode callAdminLlm(String instruction, String adminUser) throws Exception {
        if (geminiKey.isEmpty() && openaiKey.isEmpty()) {
            return null;
        }
        String systemPrompt = buildAdminSystemPrompt(adminUser);

        if (!geminiKey.isEmpty()) {
            String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/" + geminiModel + ":generateContent?key=" + geminiKey;
            Map<String, Object> payload = Map.of(
                    "systemInstruction", Map.of("parts", List.of(Map.of("text", systemPrompt))),
                    "contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", instruction)))),
                    "generationConfig", Map.of(
                            "temperature", 0.25,
                            "maxOutputTokens", 500,
                            "responseMimeType", "application/json"
                    )
            );
            String raw = http.post().uri(endpoint).contentType(MediaType.APPLICATION_JSON).body(payload).retrieve().body(String.class);
            String text = mapper.readTree(raw).path("candidates").path(0).path("content").path("parts").path(0).path("text").asText();
            return mapper.readTree(stripJsonFences(text));
        } else {
            Map<String, Object> payload = Map.of(
                    "model", openaiModel,
                    "messages", List.of(
                            Map.of("role", "system", "content", systemPrompt),
                            Map.of("role", "user", "content", instruction)
                    ),
                    "temperature", 0.25,
                    "response_format", Map.of("type", "json_object")
            );
            String raw = http.post()
                    .uri(openaiBase + "/chat/completions")
                    .header("Authorization", "Bearer " + openaiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);
            String text = mapper.readTree(raw).path("choices").path(0).path("message").path("content").asText();
            return mapper.readTree(stripJsonFences(text));
        }
    }

    private String buildAdminSystemPrompt(String adminUser) {
        String now = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        long totalCitas = citaRepository.count();
        long totalClientes = clienteRepository.count();
        long totalTratamientos = tratamientoRepository.count();
        long totalSocias = sociaRepository.count();

        return "Eres LIVI en MODO ADMINISTRADOR PRIVADO para Linda Mamá Spa (hablando con " + adminUser + "). "
                + "Fecha/hora actual: " + now + ". "
                + "Estado actual BD: " + totalCitas + " citas, " + totalClientes + " clientes, " + totalTratamientos + " tratamientos, " + totalSocias + " socias.\n"
                + "Tienes acceso completo a la aplicación, base de datos y almacenamiento (uploads/).\n"
                + "Responde SIEMPRE en JSON válido con esta estructura:\n"
                + "{\n"
                + "  \"reply\": \"Respuesta clara y directa para el administrador\",\n"
                + "  \"action\": \"NONE | RESUMEN_FINANZAS | LISTAR_CITAS | CREAR_CITA | CAMBIAR_ESTADO_CITA | ELIMINAR_CITA | LISTAR_TRATAMIENTOS | ACTUALIZAR_PRECIO_TRATAMIENTO | CREAR_TRATAMIENTO | BUSCAR_CLIENTE | LISTAR_SOCIAS | REGISTRAR_EGRESO | LISTAR_ARCHIVOS | ELIMINAR_ARCHIVO | HABLAR_EN_TOTEM\",\n"
                + "  \"params\": { ... },\n"
                + "  \"requiresConfirmation\": false,\n"
                + "  \"confirmSummary\": \"Resumen corto si requiresConfirmation es true\",\n"
                + "  \"speakOnTotem\": false,\n"
                + "  \"emotion\": \"HAPPY\"\n"
                + "}\n"
                + "Parámetros por acción:\n"
                + "- CREAR_CITA: nombre, telefono, tratamiento, fechaHora (yyyy-MM-ddTHH:mm)\n"
                + "- CAMBIAR_ESTADO_CITA: citaId (número), estado (PENDIENTE|CONFIRMADA|COMPLETADA|CANCELADA)\n"
                + "- ELIMINAR_CITA (siempre requiresConfirmation=true): citaId (número)\n"
                + "- ACTUALIZAR_PRECIO_TRATAMIENTO: nombreOTexto, nuevoPrecio (entero), precioPromo (entero opcional), enPromocion (boolean opcional)\n"
                + "- CREAR_TRATAMIENTO: nombre, precio (entero), duracionMinutos (entero), categoria, descripcion\n"
                + "- BUSCAR_CLIENTE: query (nombre o teléfono)\n"
                + "- REGISTRAR_EGRESO: descripcion, monto (número), metodoSalida (EFECTIVO|TRANSFERENCIA), categoria\n"
                + "- ELIMINAR_ARCHIVO (siempre requiresConfirmation=true): rutaRelativa (dentro de uploads/)\n"
                + "- HABLAR_EN_TOTEM: texto (lo que Livi dirá en el televisor/tótem)\n";
    }

    private AdminLiviResponse handlePlannedAction(JsonNode plan, boolean forceSpeakOnTotem) {
        String reply = plan.path("reply").asText("Listo.");
        String action = plan.path("action").asText("NONE").toUpperCase(Locale.ROOT);
        boolean requiresConfirmation = plan.path("requiresConfirmation").asBoolean(false);
        String confirmSummary = plan.path("confirmSummary").asText(reply);
        boolean speakOnTotem = forceSpeakOnTotem || plan.path("speakOnTotem").asBoolean(false);
        Emotion emotion = Emotion.fromStringOrDefault(plan.path("emotion").asText("HAPPY"), Emotion.HAPPY);

        Map<String, Object> params = mapper.convertValue(plan.path("params"), Map.class);
        if (params == null) params = Map.of();

        if (requiresConfirmation || "ELIMINAR_CITA".equals(action) || "ELIMINAR_ARCHIVO".equals(action)) {
            String token = UUID.randomUUID().toString();
            pendingActions.put(token, new PendingAdminAction(action, params, confirmSummary, speakOnTotem, emotion));
            return new AdminLiviResponse(reply, "PENDING_CONFIRMATION", null, true, token, confirmSummary, false);
        }

        return executeAction(action, params, reply, speakOnTotem, emotion);
    }

    @Transactional
    protected AdminLiviResponse executeAction(String action, Map<String, Object> params, String defaultReply, boolean speakOnTotem, Emotion emotion) {
        Object data = null;
        String finalReply = defaultReply;

        try {
            switch (action) {
                case "RESUMEN_FINANZAS" -> {
                    LocalDate hoy = LocalDate.now();
                    LocalDateTime inicio = hoy.atStartOfDay();
                    LocalDateTime fin = hoy.atTime(23, 59, 59);
                    List<Venta> ventasHoy = ventaRepository.findAll().stream()
                            .filter(v -> v.getFechaHora() != null && !v.getFechaHora().isBefore(inicio) && !v.getFechaHora().isAfter(fin))
                            .toList();
                    double totalVentas = ventasHoy.stream().mapToDouble(v -> v.getTotalPagado() != null ? v.getTotalPagado() : 0.0).sum();
                    List<Egreso> egresosHoy = egresoRepository.findAll().stream()
                            .filter(e -> e.getFechaHora() != null && !e.getFechaHora().isBefore(inicio) && !e.getFechaHora().isAfter(fin))
                            .toList();
                    double totalEgresos = egresosHoy.stream().mapToDouble(e -> e.getMonto() != null ? e.getMonto() : 0.0).sum();
                    long totalCortes = corteZRepository.count();
                    data = Map.of(
                            "ventasHoyCount", ventasHoy.size(),
                            "totalVentasHoy", totalVentas,
                            "egresosHoyCount", egresosHoy.size(),
                            "totalEgresosHoy", totalEgresos,
                            "balanceHoy", totalVentas - totalEgresos,
                            "cortesZRegistrados", totalCortes
                    );
                    finalReply = String.format("Hoy llevas %d ventas por $%.0f y %d egresos por $%.0f. Balance neto de hoy: $%.0f.",
                            ventasHoy.size(), totalVentas, egresosHoy.size(), totalEgresos, (totalVentas - totalEgresos));
                }
                case "LISTAR_CITAS" -> {
                    List<Cita> todas = citaRepository.findAll();
                    List<Map<String, Object>> resumen = todas.stream()
                            .sorted(Comparator.comparing(Cita::getFechaHora, Comparator.nullsLast(Comparator.reverseOrder())))
                            .limit(20)
                            .map(c -> {
                                Map<String, Object> m = new LinkedHashMap<>();
                                m.put("id", c.getId());
                                m.put("cliente", c.getCliente() != null ? c.getCliente().getNombre() : "Sin cliente");
                                m.put("telefono", c.getCliente() != null ? c.getCliente().getTelefono() : "");
                                m.put("tratamiento", c.getNombreTratamiento());
                                m.put("fechaHora", c.getFechaHora() != null ? c.getFechaHora().toString() : "");
                                m.put("estado", c.getEstado());
                                return m;
                            }).toList();
                    data = resumen;
                    finalReply = "Hay " + todas.size() + " citas en el sistema. Te muestro las " + resumen.size() + " más recientes.";
                }
                case "CREAR_CITA" -> {
                    String nombre = str(params.get("nombre"));
                    String telefono = str(params.get("telefono"));
                    String tratamiento = str(params.get("tratamiento"));
                    LocalDateTime fh = LocalDateTime.parse(str(params.get("fechaHora")).replace(" ", "T"));
                    Cliente cli = clienteService.resolverORegistrarCliente(null, nombre, telefono, null);
                    Cita c = new Cita();
                    c.setCliente(cli);
                    c.setNombreTratamiento(tratamiento);
                    c.setFechaHora(fh);
                    c.setEstado("CONFIRMADA");
                    c.setFechaCreacion(LocalDateTime.now());
                    Cita saved = citaRepository.save(c);
                    data = Map.of("citaId", saved.getId(), "cliente", cli.getNombre(), "fechaHora", fh.toString());
                    finalReply = "Cita #" + saved.getId() + " creada para " + cli.getNombre() + " (" + tratamiento + ").";
                }
                case "CAMBIAR_ESTADO_CITA" -> {
                    Long id = Long.valueOf(str(params.get("citaId")));
                    String estado = str(params.get("estado")).toUpperCase(Locale.ROOT);
                    Cita c = citaRepository.findById(id).orElseThrow();
                    c.setEstado(estado);
                    citaRepository.save(c);
                    data = Map.of("citaId", id, "nuevoEstado", estado);
                    finalReply = "Cita #" + id + " actualizada a estado " + estado + ".";
                }
                case "ELIMINAR_CITA" -> {
                    Long id = Long.valueOf(str(params.get("citaId")));
                    citaRepository.deleteById(id);
                    data = Map.of("eliminadaId", id);
                    finalReply = "Cita #" + id + " eliminada correctamente.";
                }
                case "LISTAR_TRATAMIENTOS" -> {
                    List<Tratamiento> list = tratamientoRepository.findAll();
                    data = list;
                    finalReply = "El catálogo tiene " + list.size() + " tratamientos registrados.";
                }
                case "ACTUALIZAR_PRECIO_TRATAMIENTO" -> {
                    String q = str(params.get("nombreOTexto")).toLowerCase(Locale.ROOT);
                    Tratamiento match = tratamientoRepository.findAll().stream()
                            .filter(t -> t.getNombre() != null && t.getNombre().toLowerCase(Locale.ROOT).contains(q))
                            .findFirst().orElseThrow();
                    if (params.get("nuevoPrecio") != null) {
                        match.setPrecio(Integer.valueOf(str(params.get("nuevoPrecio"))));
                    }
                    if (params.get("precioPromo") != null) {
                        match.setPrecioPromo(Integer.valueOf(str(params.get("precioPromo"))));
                    }
                    if (params.get("enPromocion") != null) {
                        match.setEnPromocion(Boolean.parseBoolean(str(params.get("enPromocion"))));
                    }
                    tratamientoRepository.save(match);
                    spaCatalog.syncFromEasyPanel();
                    data = match;
                    finalReply = "Tratamiento '" + match.getNombre() + "' actualizado (precio $" + match.getPrecio() + ") y sincronizado con Livi.";
                }
                case "CREAR_TRATAMIENTO" -> {
                    Tratamiento t = new Tratamiento();
                    t.setNombre(str(params.get("nombre")));
                    t.setPrecio(Integer.valueOf(str(params.getOrDefault("precio", 0))));
                    t.setDuracionMinutos(Integer.valueOf(str(params.getOrDefault("duracionMinutos", 60))));
                    t.setCategoria(str(params.getOrDefault("categoria", "SPA")));
                    t.setDescripcion(str(params.getOrDefault("descripcion", "")));
                    Tratamiento saved = tratamientoRepository.save(t);
                    spaCatalog.syncFromEasyPanel();
                    data = saved;
                    finalReply = "Tratamiento '" + saved.getNombre() + "' creado y agregado al catálogo de Livi.";
                }
                case "BUSCAR_CLIENTE" -> {
                    String q = str(params.get("query")).toLowerCase(Locale.ROOT);
                    List<Cliente> matches = clienteRepository.findAll().stream()
                            .filter(c -> (c.getNombre() != null && c.getNombre().toLowerCase(Locale.ROOT).contains(q))
                                    || (c.getTelefono() != null && c.getTelefono().contains(q)))
                            .limit(15)
                            .toList();
                    data = matches;
                    finalReply = "Encontré " + matches.size() + " cliente(s) coincidente(s).";
                }
                case "LISTAR_SOCIAS" -> {
                    List<Socia> socias = sociaRepository.findAll();
                    data = socias.stream().map(s -> Map.of(
                            "id", s.getId(),
                            "nombre", s.getNombre() != null ? s.getNombre() : "",
                            "especialidad", s.getEspecialidad() != null ? s.getEspecialidad() : "",
                            "activa", s.isActiva()
                    )).toList();
                    finalReply = "Hay " + socias.size() + " socias registradas en Linda Mamá Spa.";
                }
                case "REGISTRAR_EGRESO" -> {
                    Egreso e = new Egreso();
                    e.setDescripcion(str(params.get("descripcion")));
                    e.setMonto(Double.valueOf(str(params.get("monto"))));
                    e.setMetodoSalida(str(params.getOrDefault("metodoSalida", "EFECTIVO")).toUpperCase(Locale.ROOT));
                    e.setCategoria(str(params.getOrDefault("categoria", "OTROS")));
                    e.setFechaHora(LocalDateTime.now());
                    Egreso saved = egresoRepository.save(e);
                    data = saved;
                    finalReply = "Egreso registrado (#" + saved.getId() + "): " + saved.getDescripcion() + " por $" + saved.getMonto() + ".";
                }
                case "LISTAR_ARCHIVOS" -> {
                    Path uploadsRoot = Paths.get("uploads").toAbsolutePath().normalize();
                    List<String> files = new ArrayList<>();
                    if (Files.exists(uploadsRoot)) {
                        try (Stream<Path> walk = Files.walk(uploadsRoot, 3)) {
                            files = walk.filter(Files::isRegularFile)
                                    .map(p -> uploadsRoot.relativize(p).toString().replace("\\", "/"))
                                    .limit(100)
                                    .collect(Collectors.toList());
                        }
                    }
                    data = files;
                    finalReply = "Hay " + files.size() + " archivo(s) en el almacenamiento (uploads/).";
                }
                case "ELIMINAR_ARCHIVO" -> {
                    Path uploadsRoot = Paths.get("uploads").toAbsolutePath().normalize();
                    Path target = uploadsRoot.resolve(str(params.get("rutaRelativa"))).normalize();
                    if (!target.startsWith(uploadsRoot) || !Files.exists(target)) {
                        finalReply = "Archivo no encontrado o ruta inválida dentro de uploads/.";
                    } else {
                        Files.delete(target);
                        data = Map.of("eliminado", str(params.get("rutaRelativa")));
                        finalReply = "Archivo eliminado del almacenamiento.";
                    }
                }
                case "HABLAR_EN_TOTEM" -> {
                    String texto = str(params.getOrDefault("texto", defaultReply));
                    speakInTotem(texto, emotion);
                    finalReply = "Enviado al televisor/tótem: \"" + texto + "\"";
                    return new AdminLiviResponse(finalReply, action, null, false, null, null, true);
                }
                default -> {
                    // NONE: solo responde en texto
                }
            }
        } catch (Exception ex) {
            log.error("Error ejecutando acción admin {}", action, ex);
            finalReply = "No pude completar la acción " + action + ": " + ex.getMessage();
        }

        if (speakOnTotem && !"NONE".equals(action)) {
            speakInTotem(finalReply, emotion);
        }

        return new AdminLiviResponse(finalReply, action, data, false, null, null, speakOnTotem);
    }

    private AdminLiviResponse handleLocalFallback(String clean, boolean forceSpeakOnTotem) {
        String lower = clean.toLowerCase(Locale.ROOT);
        if (lower.startsWith("di en el tele:") || lower.startsWith("di:") || lower.startsWith("habla:")) {
            String msg = clean.substring(clean.indexOf(':') + 1).trim();
            return executeAction("HABLAR_EN_TOTEM", Map.of("texto", msg), msg, true, Emotion.HAPPY);
        }

        // Comandos locales directos sin IA: confirmar/completar/cancelar/eliminar cita por ID
        java.util.regex.Matcher citaStateMatcher = java.util.regex.Pattern
                .compile("(confirmar|completar|cancelar)\\s+cita\\s+#?(\\d+)")
                .matcher(lower);
        if (citaStateMatcher.find()) {
            String verbo = citaStateMatcher.group(1);
            String id = citaStateMatcher.group(2);
            String estado = switch (verbo) {
                case "confirmar" -> "CONFIRMADA";
                case "completar" -> "COMPLETADA";
                default -> "CANCELADA";
            };
            return executeAction("CAMBIAR_ESTADO_CITA", Map.of("citaId", id, "estado", estado), "", forceSpeakOnTotem, Emotion.HAPPY);
        }

        java.util.regex.Matcher delCitaMatcher = java.util.regex.Pattern
                .compile("(?:eliminar|borrar)\\s+cita\\s+#?(\\d+)")
                .matcher(lower);
        if (delCitaMatcher.find()) {
            String id = delCitaMatcher.group(1);
            String token = UUID.randomUUID().toString();
            String summary = "Eliminar permanentemente la cita #" + id;
            pendingActions.put(token, new PendingAdminAction("ELIMINAR_CITA", Map.of("citaId", id), summary, forceSpeakOnTotem, Emotion.SURPRISED));
            return new AdminLiviResponse("Confirma si deseas eliminar la cita #" + id + ".", "PENDING_CONFIRMATION", null, true, token, summary, false);
        }

        // Cambiar precio sin IA: "cambiar precio Masaje Dorsal a 18990"
        java.util.regex.Matcher priceMatcher = java.util.regex.Pattern
                .compile("(?:cambiar|actualizar)\\s+precio\\s+(?:de\\s+)?(.+?)\\s+(?:a|en)\\s+\\$?(\\d+)")
                .matcher(lower);
        if (priceMatcher.find()) {
            String nombre = priceMatcher.group(1).trim();
            String nuevoPrecio = priceMatcher.group(2).trim();
            return executeAction("ACTUALIZAR_PRECIO_TRATAMIENTO", Map.of("nombreOTexto", nombre, "nuevoPrecio", nuevoPrecio), "", forceSpeakOnTotem, Emotion.HAPPY);
        }

        // Registrar egreso sin IA: "egreso compra toallas 15000" o "gasto cafe 5000"
        java.util.regex.Matcher egresoMatcher = java.util.regex.Pattern
                .compile("(?:egreso|gasto)\\s+(.+?)\\s+\\$?(\\d+(?:\\.\\d+)?)")
                .matcher(lower);
        if (egresoMatcher.find()) {
            String desc = egresoMatcher.group(1).trim();
            String monto = egresoMatcher.group(2).trim();
            return executeAction("REGISTRAR_EGRESO", Map.of("descripcion", desc, "monto", monto, "metodoSalida", "EFECTIVO", "categoria", "OTROS"), "", forceSpeakOnTotem, Emotion.HAPPY);
        }

        // Buscar cliente sin IA: "buscar cliente Maria" o "cliente 987654"
        java.util.regex.Matcher cliMatcher = java.util.regex.Pattern
                .compile("(?:buscar\\s+cliente|cliente)\\s+(.+)")
                .matcher(lower);
        if (cliMatcher.find()) {
            String q = cliMatcher.group(1).trim();
            return executeAction("BUSCAR_CLIENTE", Map.of("query", q), "", forceSpeakOnTotem, Emotion.HAPPY);
        }

        if (lower.contains("venta") || lower.contains("finanza") || lower.contains("caja") || lower.contains("resumen")) {
            return executeAction("RESUMEN_FINANZAS", Map.of(), "", forceSpeakOnTotem, Emotion.HAPPY);
        }
        if (lower.contains("cita") || lower.contains("agenda")) {
            return executeAction("LISTAR_CITAS", Map.of(), "", forceSpeakOnTotem, Emotion.HAPPY);
        }
        if (lower.contains("tratamiento") || lower.contains("catalogo") || lower.contains("precio")) {
            return executeAction("LISTAR_TRATAMIENTOS", Map.of(), "", forceSpeakOnTotem, Emotion.HAPPY);
        }
        if (lower.contains("archivo") || lower.contains("storage") || lower.contains("upload")) {
            return executeAction("LISTAR_ARCHIVOS", Map.of(), "", forceSpeakOnTotem, Emotion.HAPPY);
        }
        if (lower.contains("socia") || lower.contains("masajista")) {
            return executeAction("LISTAR_SOCIAS", Map.of(), "", forceSpeakOnTotem, Emotion.HAPPY);
        }
        if (forceSpeakOnTotem) {
            return executeAction("HABLAR_EN_TOTEM", Map.of("texto", clean), clean, true, Emotion.HAPPY);
        }
        return new AdminLiviResponse("Modo local sin IA activo. Comandos directos disponibles: 'resumen de ventas', 'listar citas', 'confirmar/completar/cancelar cita 12', 'eliminar cita 12', 'buscar cliente Ana', 'cambiar precio Masaje Dorsal a 18990', 'egreso toallas 15000', 'listar tratamientos', 'listar socias', 'listar archivos', o 'di: tu mensaje'.", "NONE", null, false, null, null, false);
    }

    private void speakInTotem(String text, Emotion emotion) {
        if (text == null || text.isBlank()) return;
        memory.recordTurn("ADMIN_LIVI", text, emotion);
        RobotCommandMessage cmd = RobotCommandMessage.speak(emotion, text, "ADMIN_LIVI");
        broker.convertAndSend("/topic/robot-state", cmd);
        broker.convertAndSend("/topic/telemetry", memory.snapshot("LIVI-ADMIN"));
    }

    private String stripJsonFences(String raw) {
        if (raw == null) return "{}";
        return raw.trim().replaceAll("^```(?:json)?", "").replaceAll("```$", "").trim();
    }

    private String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
