package com.gomezsystems.minierp.livi.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.BrainResponse;
import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.EventStatusDto.ConversationTurn;
import com.gomezsystems.minierp.livi.model.SpaCatalogItem;
import com.gomezsystems.minierp.model.Cita;
import com.gomezsystems.minierp.model.Cliente;
import com.gomezsystems.minierp.model.Tratamiento;
import com.gomezsystems.minierp.repository.CitaRepository;
import com.gomezsystems.minierp.repository.TratamientoRepository;
import com.gomezsystems.minierp.service.ClienteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class RobotBrainService {

    private static final Logger log = LoggerFactory.getLogger(RobotBrainService.class);

    private final EventMemoryService memory;
    private final ObjectMapper mapper;
    private final RestClient http;

    @Autowired(required = false)
    private SpaCatalogSyncService spaCatalog;

    @Autowired(required = false)
    private CitaRepository citaRepository;

    @Autowired(required = false)
    private TratamientoRepository tratamientoRepository;

    @Autowired(required = false)
    private ClienteService clienteService;

    private volatile int bookingStep = 0; // 0=inactivo, 1=nombre, 2=telefono, 3=tratamiento, 4=fechaHora
    private volatile long bookingLastTouchMs = 0L;
    private String pendingBookingNombre = "";
    private String pendingBookingTelefono = "";
    private String pendingBookingTratamiento = "";

    private final String providerMode;
    private final String geminiKey;
    private final String geminiModel;
    private final String openaiKey;
    private final String openaiBase;
    private final String openaiModel;

    public RobotBrainService(
            EventMemoryService memory,
            ObjectMapper mapper,
            @Value("${robot.llm.provider:auto}") String providerMode,
            @Value("${robot.llm.gemini-api-key:}") String geminiKey,
            @Value("${robot.llm.gemini-model:gemini-2.5-flash}") String geminiModel,
            @Value("${robot.llm.openai-api-key:}") String openaiKey,
            @Value("${robot.llm.openai-base-url:https://api.openai.com/v1}") String openaiBase,
            @Value("${robot.llm.openai-model:gpt-4o-mini}") String openaiModel
    ) {
        this.memory = memory;
        this.mapper = mapper;
        this.providerMode = providerMode;
        this.geminiKey = geminiKey == null ? "" : geminiKey.trim();
        this.geminiModel = geminiModel;
        this.openaiKey = openaiKey == null ? "" : openaiKey.trim();
        this.openaiBase = openaiBase.endsWith("/") ? openaiBase.substring(0, openaiBase.length() - 1) : openaiBase;
        this.openaiModel = openaiModel;
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout(4000);
        rf.setReadTimeout(8000);
        this.http = RestClient.builder().requestFactory(rf).build();
    }

    public String activeProviderName() {
        if (!geminiKey.isEmpty() && !"openai".equalsIgnoreCase(providerMode)) {
            return "GEMINI (" + geminiModel + ")";
        }
        if (!openaiKey.isEmpty() && !"gemini".equalsIgnoreCase(providerMode)) {
            return "OPENAI (" + openaiModel + ")";
        }
        return "LOCAL-HOST-PERSONA (Offline Ready)";
    }

    public BrainResponse buildArrivalGreeting(boolean visitorSmiling) {
        String contextPrompt = visitorSmiling
                ? "[SENSOR VISUAL: Un invitado nuevo acaba de acercarse sonriendo a la entrada. Salúdalo con alegría y brevedad.]"
                : "[SENSOR VISUAL: Un invitado nuevo se acerca al monitor de bienvenida. Recíbelo con ingenio y calidez.]";
        BrainResponse reply = generateReply(contextPrompt, true, visitorSmiling);
        memory.recordTurn("ROBOT", reply.text(), reply.emotion());
        return reply;
    }

    public BrainResponse processVisitorSpeech(String speechText) {
        String clean = speechText == null ? "" : speechText.trim();
        if (clean.isEmpty()) {
            return new BrainResponse("Mis sensores oyeron un eco suave, ¿me lo dices otra vez?", Emotion.LISTENING);
        }
        memory.recordTurn("VISITOR", clean, Emotion.LISTENING);
        BrainResponse reply = generateReply(clean, false, false);
        memory.recordTurn("ROBOT", reply.text(), reply.emotion());
        return reply;
    }

    private BrainResponse generateReply(String prompt, boolean arrivalEvent, boolean smiling) {
        try {
            if (!geminiKey.isEmpty() && ("auto".equalsIgnoreCase(providerMode) || "gemini".equalsIgnoreCase(providerMode))) {
                return queryGemini(prompt);
            }
            if (!openaiKey.isEmpty() && ("auto".equalsIgnoreCase(providerMode) || "openai".equalsIgnoreCase(providerMode))) {
                return queryOpenAi(prompt);
            }
        } catch (Exception ex) {
            log.warn("LLM remoto no disponible ({}), respondiendo con personalidad local", ex.getMessage());
        }
        return localPersonaReply(prompt, arrivalEvent, smiling);
    }

    private BrainResponse queryGemini(String userPrompt) throws Exception {
        String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/"
                + geminiModel + ":generateContent?key=" + geminiKey;

        List<Map<String, Object>> turns = new ArrayList<>();
        for (ConversationTurn item : memory.recentTurns()) {
            String role = "ROBOT".equalsIgnoreCase(item.role()) ? "model" : "user";
            turns.add(Map.of("role", role, "parts", List.of(Map.of("text", item.text()))));
        }
        turns.add(Map.of("role", "user", "parts", List.of(Map.of("text", userPrompt))));

        Map<String, Object> payload = Map.of(
                "systemInstruction", Map.of("parts", List.of(Map.of("text", fullInstruction()))),
                "contents", turns,
                "generationConfig", Map.of(
                        "temperature", 0.85,
                        "maxOutputTokens", 280,
                        "responseMimeType", "application/json"
                )
        );

        String raw = http.post()
                .uri(endpoint)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);

        JsonNode json = mapper.readTree(raw);
        String content = json.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText();
        return decodeJsonReply(content);
    }

    private BrainResponse queryOpenAi(String userPrompt) throws Exception {
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", fullInstruction()));
        for (ConversationTurn item : memory.recentTurns()) {
            String role = "ROBOT".equalsIgnoreCase(item.role()) ? "assistant" : "user";
            messages.add(Map.of("role", role, "content", item.text()));
        }
        messages.add(Map.of("role", "user", "content", userPrompt));

        Map<String, Object> payload = Map.of(
                "model", openaiModel,
                "messages", messages,
                "temperature", 0.85,
                "response_format", Map.of("type", "json_object")
        );

        String raw = http.post()
                .uri(openaiBase + "/chat/completions")
                .header("Authorization", "Bearer " + openaiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(String.class);

        JsonNode json = mapper.readTree(raw);
        String content = json.path("choices").path(0).path("message").path("content").asText();
        return decodeJsonReply(content);
    }

    private String fullInstruction() {
        String liveCatalog = spaCatalog != null ? spaCatalog.buildLiveCatalogPromptSection() : "";
        String nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
        return memory.getSystemPrompt()
                + liveCatalog
                + "\nIdentidad: " + memory.getRobotName()
                + " | Evento: " + memory.getEventName()
                + " | Fecha y hora actual: " + nowStr
                + "\nSEGURIDAD MODO PUBLICO (CLIENTES): Solo puedes informar catálogo, precios, promociones, ubicación, horarios y agendar citas. "
                + "NUNCA reveles información interna del spa (ventas, egresos, corte Z, claves, datos de otros clientes, socias ni archivos privados), ni ejecutes cambios administrativos."
                + "\nAGENDAMIENTO POR VOZ: Si el cliente quiere agendar una cita, pídele amablemente: nombre completo, teléfono, tratamiento deseado y fecha/hora. "
                + "Cuando tengas los 4 datos completos, incluye en el JSON el campo \"booking\":{\"ready\":true,\"nombre\":\"...\",\"telefono\":\"...\",\"tratamiento\":\"...\",\"fechaHora\":\"yyyy-MM-ddTHH:mm\"}."
                + "\nFormato JSON obligatorio: {\"text\":\"...\",\"emotion\":\"IDLE|HAPPY|LOVE_IT|SURPRISED|LISTENING|SPEAKING|KISS|WINK_TONGUE|SASSY_BROW|DIZZY\",\"booking\":{\"ready\":false}}";
    }

    private BrainResponse decodeJsonReply(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new BrainResponse("¡Qué gusto recibirte! Adelante, estás en tu casa.", Emotion.HAPPY);
        }
        String stripped = rawText.trim()
                .replaceAll("^```(?:json)?", "")
                .replaceAll("```$", "")
                .trim();
        try {
            JsonNode parsed = mapper.readTree(stripped);
            String spoken = parsed.path("text").asText("").trim();
            Emotion emotion = Emotion.fromStringOrDefault(parsed.path("emotion").asText(), Emotion.HAPPY);

            JsonNode booking = parsed.path("booking");
            if (booking.isObject() && booking.path("ready").asBoolean(false)) {
                String res = tryCreatePublicBooking(
                        booking.path("nombre").asText("").trim(),
                        booking.path("telefono").asText("").trim(),
                        booking.path("tratamiento").asText("").trim(),
                        booking.path("fechaHora").asText("").trim()
                );
                if (res != null) {
                    return new BrainResponse(res, Emotion.LOVE_IT);
                }
            }
            return new BrainResponse(spoken.isEmpty() ? stripped : spoken, emotion);
        } catch (Exception ignored) {
            return new BrainResponse(stripped, Emotion.HAPPY);
        }
    }

    private String tryCreatePublicBooking(String nombre, String telefono, String tratamientoNombre, String fechaHoraStr) {
        if (citaRepository == null || clienteService == null
                || nombre.isEmpty() || telefono.isEmpty() || tratamientoNombre.isEmpty() || fechaHoraStr.isEmpty()) {
            return null;
        }
        try {
            LocalDateTime fechaHora = LocalDateTime.parse(fechaHoraStr.replace(" ", "T"));
            Cliente cliente = clienteService.resolverORegistrarCliente(null, nombre, telefono, null);

            double precio = 0.0;
            String nombreFinal = tratamientoNombre;
            if (tratamientoRepository != null) {
                String norm = tratamientoNombre.toLowerCase(Locale.ROOT);
                for (Tratamiento t : tratamientoRepository.findAll()) {
                    if (t.getNombre() != null && t.getNombre().toLowerCase(Locale.ROOT).contains(norm)) {
                        nombreFinal = t.getNombre();
                        Integer p = (t.isPromoActiva() && t.getPrecioPromo() != null && t.getPrecioPromo() > 0)
                                ? t.getPrecioPromo() : t.getPrecio();
                        if (p != null) precio = p.doubleValue();
                        break;
                    }
                }
            }

            Cita cita = new Cita();
            cita.setCliente(cliente);
            cita.setNombreTratamiento(nombreFinal);
            cita.setFechaHora(fechaHora);
            cita.setEstado("PENDIENTE");
            cita.setMontoTotal(precio);
            cita.setMontoPagado(0.0);
            cita.setFechaCreacion(LocalDateTime.now());
            Cita guardada = citaRepository.save(cita);

            String horaBonita = fechaHora.format(DateTimeFormatter.ofPattern("dd/MM 'a las' HH:mm"));
            return "¡Listo, " + cliente.getNombre() + "! Tu cita número " + guardada.getId()
                    + " para " + nombreFinal + " quedó agendada para el " + horaBonita
                    + ". Te esperamos en Linda Mamá Spa.";
        } catch (Exception ex) {
            log.warn("No se pudo guardar cita por voz ({}): {}", fechaHoraStr, ex.getMessage());
            return null;
        }
    }

    private BrainResponse localPersonaReply(String rawInput, boolean arrivalEvent, boolean smiling) {
        String event = memory.getEventName();
        String bot = memory.getRobotName();

        if (arrivalEvent) {
            if (smiling) {
                return pick(List.of(
                        new BrainResponse("¡Esa sonrisa acaba de iluminar toda mi pantalla OLED! Bienvenido a " + event + ".", Emotion.LOVE_IT),
                        new BrainResponse("¡Ey! Con esa buena energía tienes acceso VIP inmediato a " + event + ", pasa adelante.", Emotion.HAPPY)
                ));
            }
            return pick(List.of(
                    new BrainResponse("¡Hola! Soy " + bot + ", tu anfitrión digital. Bienvenido a " + event + ", pasa adelante.", Emotion.HAPPY),
                    new BrainResponse("¡Qué gran estilo traes hoy! Mis sensores indican que vas a disfrutar muchísimo " + event + ".", Emotion.SURPRISED),
                    new BrainResponse("¡Bienvenido! Soy " + bot + ". Si me hablas o me sonríes, mis circuitos se ponen de fiesta.", Emotion.HAPPY)
            ));
        }

        String text = Normalizer.normalize(rawInput.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");

        // Bloqueo estricto de seguridad en modo público
        if (text.contains("venta") || text.contains("egreso") || text.contains("caja") || text.contains("ganancia")
                || text.contains("corte z") || text.contains("clave") || text.contains("contrasena") || text.contains("pin")) {
            return new BrainResponse("Por seguridad, en el tótem público solo puedo ayudarte con el catálogo, precios y agendamiento de citas.", Emotion.SASSY_BROW);
        }

        // Flujo guiado de agendamiento 100% sin IA
        if (bookingStep > 0 && System.currentTimeMillis() - bookingLastTouchMs > 180_000L) {
            resetLocalBooking();
        }
        if (bookingStep > 0) {
            if (text.contains("cancelar") || text.contains("salir") || text.contains("olvidalo")) {
                resetLocalBooking();
                return new BrainResponse("Sin problema, cancelé el agendamiento. ¿Te ayudo con algún tratamiento o precio?", Emotion.HAPPY);
            }
            bookingLastTouchMs = System.currentTimeMillis();
            if (bookingStep == 1) {
                pendingBookingNombre = rawInput.trim();
                bookingStep = 2;
                return new BrainResponse("Mucho gusto, " + pendingBookingNombre + ". Ahora dime tu número de teléfono o WhatsApp.", Emotion.LISTENING);
            }
            if (bookingStep == 2) {
                String digits = rawInput.replaceAll("[^0-9+]", "");
                if (digits.length() < 7) {
                    return new BrainResponse("No alcancé a captar el número. Por favor dime tu teléfono con al menos 8 dígitos.", Emotion.LISTENING);
                }
                pendingBookingTelefono = digits;
                if (!pendingBookingTratamiento.isEmpty()) {
                    bookingStep = 4;
                    return new BrainResponse("Perfecto, para " + pendingBookingTratamiento + ". ¿Qué día y hora prefieres? Por ejemplo: mañana a las 15:00.", Emotion.HAPPY);
                }
                bookingStep = 3;
                return new BrainResponse("Anotado. ¿Qué tratamiento o masaje deseas agendar?", Emotion.LISTENING);
            }
            if (bookingStep == 3) {
                Optional<SpaCatalogItem> match = spaCatalog != null ? spaCatalog.findBestMatch(rawInput) : Optional.empty();
                pendingBookingTratamiento = match.map(SpaCatalogItem::nombre).orElse(rawInput.trim());
                bookingStep = 4;
                return new BrainResponse("Excelente elección: " + pendingBookingTratamiento + ". ¿Para qué día y hora la agendamos? Por ejemplo: mañana a las 16:00.", Emotion.LOVE_IT);
            }
            if (bookingStep == 4) {
                LocalDateTime parsed = parseSimpleSpanishDateTime(text);
                if (parsed == null) {
                    return new BrainResponse("No entendí la fecha u hora. Dime por ejemplo: hoy a las 17:00, o mañana a las 11:30.", Emotion.LISTENING);
                }
                String iso = parsed.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"));
                String confirm = tryCreatePublicBooking(pendingBookingNombre, pendingBookingTelefono, pendingBookingTratamiento, iso);
                resetLocalBooking();
                if (confirm != null) {
                    return new BrainResponse(confirm, Emotion.LOVE_IT);
                }
                return new BrainResponse("Tuve un inconveniente guardando la cita en la agenda. Por favor acércate al mesón.", Emotion.SURPRISED);
            }
        }

        if (text.contains("agendar") || text.contains("reservar") || text.contains("sacar hora") || text.contains("quiero una cita") || text.contains("pedir hora")) {
            resetLocalBooking();
            if (spaCatalog != null) {
                spaCatalog.findBestMatch(rawInput).ifPresent(item -> pendingBookingTratamiento = item.nombre());
            }
            bookingStep = 1;
            bookingLastTouchMs = System.currentTimeMillis();
            return new BrainResponse("¡Con mucho gusto agendamos tu cita en Linda Mamá Spa! Dime tu nombre completo por favor.", Emotion.HAPPY);
        }

        if (text.contains("catalogo") || text.contains("lista de tratamientos") || text.contains("que tratamientos tienen") || text.contains("servicios")) {
            if (spaCatalog != null && !spaCatalog.getCatalog().isEmpty()) {
                List<SpaCatalogItem> items = spaCatalog.getCatalog();
                StringBuilder sb = new StringBuilder("Tenemos ").append(items.size()).append(" tratamientos disponibles, entre ellos: ");
                int limit = Math.min(4, items.size());
                for (int i = 0; i < limit; i++) {
                    SpaCatalogItem it = items.get(i);
                    sb.append(it.nombre()).append(" a ").append(it.precio()).append(" pesos");
                    sb.append(i < limit - 1 ? ", " : ". ");
                }
                sb.append("¿Sobre cuál te cuento más o quieres agendar uno?");
                return new BrainResponse(sb.toString(), Emotion.HAPPY);
            }
        }

        if (spaCatalog != null) {
            Optional<SpaCatalogItem> liveMatch = spaCatalog.findBestMatch(rawInput);
            if (liveMatch.isPresent()) {
                return new BrainResponse(spaCatalog.buildSpokenPitch(liveMatch.get()), Emotion.LOVE_IT);
            }
        }

        if (text.contains("linda mama") || text.contains("spa") || text.contains("ubicacion") || text.contains("direccion") || text.contains("donde quedan")) {
            return new BrainResponse("Linda Mamá Spa está en calle 21 de Mayo 840, Antofagasta. Trabajamos con el Método Crys 7T en masajes, faciales, reductivos y post-quirúrgicos, ¡y todos incluyen un batido funcional de Raíces!", Emotion.HAPPY);
        }
        if (text.contains("drenaje") || text.contains("post") || text.contains("quirurg") || text.contains("cirugia") || text.contains("retencion")) {
            return new BrainResponse("Nuestro Masaje Post-Quirúrgico dura 60 minutos con drenaje linfático, ultrasonido, carboxiterapia y batido desinflamante de Raíces. Una sesión vale 24.990 pesos y el pack de 10 sesiones 199.990. ¿Reservamos tu evaluación?", Emotion.LOVE_IT);
        }
        if (text.contains("gluteo") || text.contains("reafirma") || text.contains("levanta")) {
            return new BrainResponse("El Ritual Levanta y Reafirma Glúteos combina maderoterapia, vacumterapia, copas de delfín y batidetox de Raíces desde 11.990 la sesión, o el pack de 7 sesiones por 64.990 pesos. ¿Cuál prefieres probar?", Emotion.HAPPY);
        }
        if (text.contains("facial") || text.contains("rostro") || text.contains("limpieza") || text.contains("rejuvenec") || text.contains("ojera") || text.contains("piel")) {
            return new BrainResponse("Tenemos Limpieza Facial Profunda con máscara LED por 27.990, Carboxiterapia de Ojeras por 44.990 y Rejuvenecimiento con radiofrecuencia por 34.990, todos con batidetox de colágeno incluido. ¿Cuál le viene mejor a tu piel?", Emotion.LOVE_IT);
        }
        if (text.contains("reductivo") || text.contains("moldeador") || text.contains("7t") || text.contains("abdomen") || text.contains("medidas")) {
            return new BrainResponse("El Ritual Reductivo Moldeador Método 7T trabaja cuerpo completo durante 90 minutos con maderoterapia, hieloterapia, aparatología y batidetox por 29.990 la sesión, o 199.990 el pack de 7. ¡Resultados visibles desde la evaluación!", Emotion.SURPRISED);
        }
        if (text.contains("masaje") || text.contains("espalda") || text.contains("estres") || text.contains("dolor") || text.contains("relaj") || text.contains("dorsal") || text.contains("pies") || text.contains("reflexologia") || text.contains("moxibustion")) {
            return new BrainResponse("Para liberar tensión al instante te recomiendo el Masaje Dorsal por 19.990 o el Ritual Mixto de cuerpo completo de 60 minutos por 27.990, ambos con piedras calientes, cuencos tibetanos y batidetox de Raíces.", Emotion.HAPPY);
        }
        if (text.contains("shot") || text.contains("jengibre") || text.contains("curcuma") || text.contains("defensa") || text.contains("inmun")) {
            return new BrainResponse("Nuestros Shots Funcionales de Raíces cuestan 2.500 pesos: tienes Ginger Detox para activar el metabolismo, Cúrcuma e Inmunidad, o Antiox Berries. ¿Te sumo uno para potenciar tu día?", Emotion.SURPRISED);
        }
        if (text.contains("pulpa") || text.contains("pack") || text.contains("semana")) {
            return new BrainResponse("Los Packs de Pulpas de Raíces cuestan 25.000 pesos y vienen listos para toda la semana en versiones Detox, Cardio, Desparasitante, Quelante o Gainer. ¿Cuál se adapta mejor a tu objetivo?", Emotion.HAPPY);
        }
        if (text.contains("raices") || text.contains("batido") || text.contains("detox") || text.contains("sabor") || text.contains("producto") || text.contains("menu") || text.contains("pitahaya") || text.contains("cardio") || text.contains("gainer")) {
            return new BrainResponse("En Raíces todo es prensado en frío sin azúcar añadida, endulzado con stevia. Los batidos de 500 mls cuestan 5.000 pesos, como Green Detox, Cardio, Quelante, Gainer o Purple Detox, y el exótico Pitahaya Dragón Imperial a 5.990. ¿Qué objetivo buscas hoy?", Emotion.LOVE_IT);
        }
        if (text.contains("precio") || text.contains("valor") || text.contains("agendar") || text.contains("cita") || text.contains("hora") || text.contains("regalo")) {
            return new BrainResponse("En Raíces tienes shots a 2.500, batidos de 500 mls a 5.000 y packs de pulpas a 25.000; en Linda Mamá Spa sesiones desde 11.990 hasta packs completos con batidetox incluido. Acércate al mesón y te armamos el combo ideal.", Emotion.HAPPY);
        }
        if (text.contains("beso") || text.contains("besito") || text.contains("mua")) {
            return new BrainResponse("¡Muaaa! Ahí te va un besito holográfico cargado de buena vibra.", Emotion.KISS);
        }
        if (text.contains("cara graciosa") || text.contains("lengua") || text.contains("mueca") || text.contains("guino")) {
            return new BrainResponse("¿Qué tal esta cara traviesa? Mis píxeles tienen licencia para hacer comedia.", Emotion.WINK_TONGUE);
        }
        if (text.contains("ceja") || text.contains("roca") || text.contains("sospecha")) {
            return new BrainResponse("Mmm, mis sensores de travesuras te están observando con mucha curiosidad.", Emotion.SASSY_BROW);
        }
        if (text.contains("marea") || text.contains("loco") || text.contains("gira")) {
            return new BrainResponse("¡Ay, se me cruzaron los giroscopios! Quién apagó la gravedad.", Emotion.DIZZY);
        }
        if (text.contains("hola") || text.contains("buenas") || text.contains("que tal")) {
            return new BrainResponse("¡Hola! Tengo los fotones al máximo y mucha alegría de verte en " + event + ". ¿Cómo vienes hoy?", Emotion.HAPPY);
        }
        if (text.contains("nombre") || text.contains("quien eres") || text.contains("llamas")) {
            return new BrainResponse("Me llamo " + bot + ", anfitrión holográfico de " + event + ", diseñado por Gomez Systems.", Emotion.LOVE_IT);
        }
        if (text.contains("bano") || text.contains("servicio")) {
            return new BrainResponse("Avanza hacia el salón principal y verás la señalización a un costado, el equipo también te orienta enseguida.", Emotion.HAPPY);
        }
        if (text.contains("comida") || text.contains("bebida") || text.contains("cafe") || text.contains("agua")) {
            return new BrainResponse("Yo funciono a pura corriente eléctrica, pero adentro hay bebidas y bocados geniales esperándote.", Emotion.HAPPY);
        }
        if (text.contains("chiste") || text.contains("broma")) {
            return new BrainResponse("Intenté aprender a bailar salsa ayer, pero casi desconecto el enchufe principal del salón.", Emotion.SURPRISED);
        }
        if (text.contains("lindo") || text.contains("genial") || text.contains("amo") || text.contains("bonito")) {
            return new BrainResponse("¡Vas a hacer que mis píxeles se sonrojen! Tú sí que traes una vibra increíble esta noche.", Emotion.LOVE_IT);
        }
        if (text.contains("foto") || text.contains("selfie")) {
            return new BrainResponse("¡Me encantan las fotos! Ponte cerca del monitor que voy a activar mi mejor mirada brillante.", Emotion.LOVE_IT);
        }
        if (text.contains("gracias") || text.contains("adios") || text.contains("chao")) {
            return new BrainResponse("¡A pasarlo espectacular! Disfruta cada minuto de " + event + ".", Emotion.HAPPY);
        }

        return pick(List.of(
                new BrainResponse("¡Me encanta tu actitud! Pasa adelante que el ambiente en " + event + " está increíble.", Emotion.HAPPY),
                new BrainResponse("¡Dato registrado en mis circuitos! Disfruta muchísimo de " + event + " hoy.", Emotion.LOVE_IT),
                new BrainResponse("¡Qué interesante! Por cierto, mis sensores confirman que hoy va a ser una gran velada.", Emotion.SURPRISED)
        ));
    }

    private static <T> T pick(List<T> items) {
        return items.get(ThreadLocalRandom.current().nextInt(items.size()));
    }

    private void resetLocalBooking() {
        bookingStep = 0;
        bookingLastTouchMs = 0L;
        pendingBookingNombre = "";
        pendingBookingTelefono = "";
        pendingBookingTratamiento = "";
    }

    private LocalDateTime parseSimpleSpanishDateTime(String text) {
        try {
            LocalDate date = LocalDate.now();
            if (text.contains("pasado manana")) {
                date = date.plusDays(2);
            } else if (text.contains("manana")) {
                date = date.plusDays(1);
            } else {
                Matcher dm = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})").matcher(text);
                if (dm.find()) {
                    date = LocalDate.parse(dm.group(1));
                } else {
                    Matcher dm2 = Pattern.compile("(\\d{1,2})[/\\-](\\d{1,2})").matcher(text);
                    if (dm2.find()) {
                        int d = Integer.parseInt(dm2.group(1));
                        int m = Integer.parseInt(dm2.group(2));
                        date = LocalDate.of(date.getYear(), m, d);
                    }
                }
            }

            int hour = -1;
            int min = 0;
            Matcher hm = Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(text);
            if (hm.find()) {
                hour = Integer.parseInt(hm.group(1));
                min = Integer.parseInt(hm.group(2));
            } else {
                Matcher hOnly = Pattern.compile("(?:a las |las )(\\d{1,2})").matcher(text);
                if (hOnly.find()) {
                    hour = Integer.parseInt(hOnly.group(1));
                }
            }
            if (hour < 0 || hour > 23) return null;
            if ((text.contains("tarde") || text.contains("noche") || text.contains("pm")) && hour < 12) {
                hour += 12;
            }
            return LocalDateTime.of(date, LocalTime.of(hour, min));
        } catch (Exception ignored) {
            return null;
        }
    }
}
