package com.gomezsystems.minierp.controller;

import com.gomezsystems.minierp.model.Cita;
import com.gomezsystems.minierp.model.Cliente;
import com.gomezsystems.minierp.repository.CitaRepository;
import com.gomezsystems.minierp.repository.ClienteRepository;
import com.mercadopago.MercadoPagoConfig;
import com.mercadopago.client.preference.PreferenceBackUrlsRequest;
import com.mercadopago.client.preference.PreferenceClient;
import com.mercadopago.client.preference.PreferenceItemRequest;
import com.mercadopago.client.preference.PreferencePayerRequest;
import com.mercadopago.client.preference.PreferenceRequest;
import com.mercadopago.resources.preference.Preference;
import com.gomezsystems.minierp.model.Socia;
import com.gomezsystems.minierp.model.Tratamiento;
import com.gomezsystems.minierp.model.Venta;
import com.gomezsystems.minierp.repository.SociaRepository;
import com.gomezsystems.minierp.repository.TratamientoRepository;
import com.gomezsystems.minierp.repository.VentaRepository;
import com.gomezsystems.minierp.service.ClienteService;
import com.gomezsystems.minierp.service.WhatsappService;
import com.mercadopago.exceptions.MPApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.view.RedirectView;

import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@RestController
@RequestMapping("/api/pagos")
public class PagoRestController {

    private static final String DEFAULT_MP_ACCESS_TOKEN = "APP_USR-5751871946510432-080417-64053e5e178846a2dff9e962057f1032-735099817";

    @Value("${mercadopago.access-token:" + DEFAULT_MP_ACCESS_TOKEN + "}")
    private String mpAccessToken;

    @Value("${robot.public-base-url:https://app.xn--lindamamspa-r7a.com}")
    private String publicBaseUrl;

    @Autowired
    private CitaRepository citaRepository;

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private ClienteService clienteService;

    @Autowired
    private VentaRepository ventaRepository;

    @Autowired
    private SociaRepository sociaRepository;

    @Autowired
    private TratamientoRepository tratamientoRepository;

    @Autowired
    private WhatsappService whatsappService;

    @PostMapping("/crear-preferencia")
    @Transactional
    public String crearPreferencia(@RequestBody Map<String, Object> datos) {
        try {
            // 1. CONFIGURACIÓN TOKEN (Tu token actual)
            MercadoPagoConfig.setAccessToken(mpAccessToken);

            // 2. EXTRACCIÓN DE DATOS CON DEFENSA
            String tituloCompleto = (String) datos.getOrDefault("titulo", "Servicio Spa");
            String titulo = tituloCompleto;
            Long sociaId = null;
            if (tituloCompleto != null && tituloCompleto.contains("|")) {
                String[] parts = tituloCompleto.split("\\|");
                titulo = parts[0];
                try {
                    sociaId = Long.parseLong(parts[1]);
                } catch (Exception e) { /* ignorar parsing de socia */ }
            }

            // Validación de Precios
            Object precioObj = datos.get("precio");
            if (precioObj == null) throw new RuntimeException("El precio del servicio es nulo.");
            BigDecimal precio = new BigDecimal(String.valueOf(precioObj));

            Object montoTotalObj = datos.get("montoTotal");
            BigDecimal montoTotalServicio = (montoTotalObj != null) ? new BigDecimal(String.valueOf(montoTotalObj)) : precio;

            String fechaAgendamientoStr = (String) datos.get("fechaAgendamiento");
            String metodoPago = (String) datos.getOrDefault("metodoPago", "mercadopago");

            // Datos del cliente
            String nombreCli = (String) datos.getOrDefault("nombre", "Cliente Web");
            String telefonoCli = (String) datos.getOrDefault("telefono", "");
            String emailCli = (String) datos.get("email");

            // 3. REGISTRO BLINDADO DE CLIENTA EN CRM (evita duplicados y actualiza ficha existente)
            Cliente clienteVenta = clienteService.resolverORegistrarCliente(null, nombreCli, telefonoCli, emailCli);

            Socia sociaAsignada = null;
            if (sociaId != null) {
                sociaAsignada = sociaRepository.findById(sociaId).orElse(null);
            }

            // 4. CREACIÓN DE LA CITA
            Cita nuevaCita = new Cita();
            nuevaCita.setCliente(clienteVenta);
            nuevaCita.setNombreTratamiento(titulo);
            nuevaCita.setTotalPagado(precio.intValue());
            nuevaCita.setMontoPagado(precio.doubleValue());
            nuevaCita.setMontoTotal(montoTotalServicio.doubleValue());
            nuevaCita.setEstado("RESERVADO"); 
            nuevaCita.setFechaCreacion(LocalDateTime.now());
            nuevaCita.setMetodoPago(metodoPago);
            nuevaCita.setSocia(sociaAsignada);

            if (fechaAgendamientoStr != null && fechaAgendamientoStr.length() >= 19) {
                try {
                    String fechaLimpia = fechaAgendamientoStr.substring(0, 19);
                    nuevaCita.setFechaHora(LocalDateTime.parse(fechaLimpia));
                } catch (Exception e) {
                    System.err.println("Error parseando fecha: " + fechaAgendamientoStr);
                }
            }

            Cita citaGuardada = citaRepository.save(nuevaCita);

            // 🔥 4.2. NOTIFICACIÓN WHATSAPP (CON ESCUDO PARA NO CANCELAR LA VENTA)
            try {
                if (sociaAsignada != null && sociaAsignada.getTelefono() != null && !sociaAsignada.getTelefono().isEmpty()) {
                    String fechaLegible = nuevaCita.getFechaHora() != null ? nuevaCita.getFechaHora().format(DateTimeFormatter.ofPattern("dd/MM HH:mm")) : "Por confirmar";
                    String msg = "🌸 *NUEVO AGENDAMIENTO* 🌸\n\n" +
                                 "Hola *" + sociaAsignada.getNombre() + "*,\n" +
                                 "Tienes una nueva cita asignada:\n" +
                                 "- *Cliente:* " + nombreCli + "\n" +
                                 "- *Servicio:* " + titulo + "\n" +
                                 "- *Fecha:* " + fechaLegible + "\n" +
                                 "- *Contacto Cliente:* " + telefonoCli + "\n\n" +
                                 "_*Linda Mamá Spa*_ ✨";
                    whatsappService.enviarMensajeTexto(sociaAsignada.getTelefono(), msg);
                }
            } catch (Exception e) {
                System.err.println("Aviso: No se pudo enviar WhatsApp a la socia, pero la venta continúa: " + e.getMessage());
            }

            // 4.5. CREACIÓN DE LA VENTA (KARDEX)
            Venta nuevaVenta = new Venta();
            nuevaVenta.setDetalle(titulo + " (Web)");
            nuevaVenta.setMontoTotal(precio.doubleValue());
            nuevaVenta.setTotalPagado(precio.doubleValue());
            nuevaVenta.setFechaHora(LocalDateTime.now());
            String tipoPago = "transferencia".equals(metodoPago) ? "TRANSFERENCIA" : "MERCADOPAGO";
            nuevaVenta.setTipoPago(tipoPago);
            nuevaVenta.setEstado("RESERVADO");
            
            if (sociaAsignada != null) {
                nuevaVenta.setSocia(sociaAsignada);
                Double pctSocia = (sociaAsignada.getPorcentajeSocia() != null) ? sociaAsignada.getPorcentajeSocia() : 0.0;
                Double montoSocia = precio.doubleValue() * (pctSocia / 100.0);
                nuevaVenta.setMontoSocia(montoSocia);
                nuevaVenta.setMontoSpa(precio.doubleValue() - montoSocia);
            } else {
                nuevaVenta.setMontoSpa(precio.doubleValue());
            }

            nuevaVenta.setCliente(clienteVenta);
            ventaRepository.save(nuevaVenta);

            // 🔥 5. DEVOLUCIÓN SEGÚN MÉTODO 🔥
            if ("transferencia".equals(metodoPago)) {
                if (emailCli != null && emailCli.toLowerCase().contains("test@gomezsystems.com")) {
                    try {
                        String fechaLegible = nuevaCita.getFechaHora() != null ? nuevaCita.getFechaHora().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm")) : "Por confirmar";
                        String msgCliente = "🌸 *CONFIRMACIÓN DE PAGO - LINDA MAMÁ SPA* 🌸\n\n" +
                                     "Hola *" + nombreCli + "*,\n" +
                                     "Te confirmamos que hemos recibido con éxito tu pago de la reserva por un valor de *$" + String.format("%,.0f", precio.doubleValue()) + "*.\n\n" +
                                     "📌 *Detalles de tu cita:*\n" +
                                     "- *Servicio:* " + titulo + "\n" +
                                     "- *Fecha y Hora:* " + fechaLegible + "\n" +
                                     "- *Especialista:* " + (sociaAsignada != null ? sociaAsignada.getNombre() : "Por asignar") + "\n\n" +
                                     "Tu agendamiento ha sido confirmado y agendado. ¡Te esperamos! ✨";
                        whatsappService.enviarMensajeTexto(telefonoCli, msgCliente);
                    } catch (Exception e) {
                        System.err.println("Error enviando WhatsApp de prueba al cliente: " + e.getMessage());
                    }
                }
                return "TRANSFERENCIA_OK|" + citaGuardada.getId();
            }

            // SI ES MERCADO PAGO, CREAMOS LA PREFERENCIA
            PreferenceItemRequest itemRequest = PreferenceItemRequest.builder()
                .title(titulo)
                .quantity(1)
                .unitPrice(precio)
                .currencyId("CLP")
                .build();

            List<PreferenceItemRequest> items = new ArrayList<>();
            items.add(itemRequest);

            PreferenceRequest preferenceRequest = PreferenceRequest.builder()
                .items(items)
                .backUrls(PreferenceBackUrlsRequest.builder()
                    .success("https://lindamama.gomezz.space/catalogo?pago=exito")
                    .failure("https://lindamama.gomezz.space/catalogo?pago=error")
                    .pending("https://lindamama.gomezz.space/catalogo?pago=pendiente")
                    .build())
                .autoReturn("approved")
                .notificationUrl("https://bot.gomezz.space/webhook/pago-confirmado")
                .externalReference("CITA_" + citaGuardada.getId() + "_VENTA_" + nuevaVenta.getId())
                .build();

            PreferenceClient client = new PreferenceClient();
            Preference preference = client.create(preferenceRequest);

            return preference.getInitPoint();

        } catch (Exception e) {
            e.printStackTrace();
            return "Error al procesar el pago: " + e.getMessage();
        }
    }

    /**
     * Pago directo por QR desde LIVI (Publicidad TV / Catálogo).
     * Al escanear el QR, consulta el precio actual real del tratamiento en BD,
     * crea la preferencia en Mercado Pago con la cuenta de Linda Mamá Spa y
     * redirige inmediatamente al checkout de Mercado Pago.
     */
    @GetMapping("/qr/{tratamientoId}")
    public RedirectView pagarDirectoPorQr(@PathVariable("tratamientoId") String tratamientoIdRaw, HttpServletRequest request) {
        try {
            Long tratamientoId = Long.parseLong(tratamientoIdRaw.replaceAll("[^0-9]", ""));
            Optional<Tratamiento> opt = tratamientoRepository.findById(tratamientoId);
            if (opt.isEmpty()) {
                return new RedirectView("/catalogo");
            }

            Tratamiento t = opt.get();
            boolean promoActiva = t.isPromoActiva();
            int precioFinal = (promoActiva && t.getPrecioPromo() != null && t.getPrecioPromo() > 0)
                    ? t.getPrecioPromo()
                    : (t.getPrecio() != null ? t.getPrecio() : 0);

            if (precioFinal <= 0) {
                return new RedirectView("/catalogo?tratamiento=" + t.getId());
            }

            MercadoPagoConfig.setAccessToken(mpAccessToken);

            String titulo = t.getNombre() != null && !t.getNombre().isBlank()
                    ? t.getNombre().trim()
                    : "Tratamiento Linda Mamá Spa";
            if (titulo.length() > 240) {
                titulo = titulo.substring(0, 240);
            }

            String baseUrl = resolveBaseUrl(request);

            PreferenceItemRequest.PreferenceItemRequestBuilder itemBuilder = PreferenceItemRequest.builder()
                    .id(String.valueOf(t.getId()))
                    .title(titulo)
                    .quantity(1)
                    .unitPrice(BigDecimal.valueOf(precioFinal))
                    .currencyId("CLP");

            if (t.getDescripcion() != null && !t.getDescripcion().isBlank()) {
                String cleanDesc = t.getDescripcion().replaceAll("\\s+", " ").trim();
                if (cleanDesc.length() > 240) {
                    cleanDesc = cleanDesc.substring(0, 237) + "...";
                }
                itemBuilder.description(cleanDesc);
            }

            if (t.getImagen() != null && !t.getImagen().isBlank()) {
                String img = t.getImagen().replaceAll("[\\u200B-\\u200D\\uFEFF\\s]", "");
                if (img.startsWith("http://") || img.startsWith("https://")) {
                    itemBuilder.pictureUrl(img);
                } else if (img.startsWith("/")) {
                    itemBuilder.pictureUrl(baseUrl + img);
                } else {
                    itemBuilder.pictureUrl(baseUrl + "/uploads/" + img);
                }
            }

            String externalRef = "LIVI_QR_TRAT_" + t.getId() + "_" + System.currentTimeMillis();

            PreferenceRequest preferenceRequest = PreferenceRequest.builder()
                    .items(Collections.singletonList(itemBuilder.build()))
                    .backUrls(PreferenceBackUrlsRequest.builder()
                            .success(baseUrl + "/api/pagos/exito")
                            .failure(baseUrl + "/catalogo?pago=error")
                            .pending(baseUrl + "/catalogo?pago=pendiente")
                            .build())
                    .autoReturn("approved")
                    .notificationUrl("https://bot.gomezz.space/webhook/pago-confirmado")
                    .externalReference(externalRef)
                    .build();

            PreferenceClient client = new PreferenceClient();
            Preference preference = client.create(preferenceRequest);

            if (preference != null && preference.getInitPoint() != null && !preference.getInitPoint().isBlank()) {
                return new RedirectView(preference.getInitPoint());
            }
            return new RedirectView("/catalogo?tratamiento=" + t.getId());
        } catch (MPApiException mpEx) {
            System.err.println("Error MercadoPago API en QR directo: " + mpEx.getStatusCode() + " - " + mpEx.getMessage());
            return new RedirectView("/catalogo");
        } catch (Exception e) {
            System.err.println("Error generando pago QR MercadoPago: " + e.getMessage());
            return new RedirectView("/catalogo");
        }
    }

    private String resolveBaseUrl(HttpServletRequest request) {
        if (request != null) {
            String fwdHost = request.getHeader("X-Forwarded-Host");
            String host = (fwdHost != null && !fwdHost.isBlank()) ? fwdHost.split(",")[0].trim() : request.getHeader("Host");
            if (host != null && !host.isBlank() && !host.startsWith("localhost") && !host.startsWith("127.0.0.1")) {
                String fwdProto = request.getHeader("X-Forwarded-Proto");
                String proto = (fwdProto != null && !fwdProto.isBlank()) ? fwdProto.split(",")[0].trim() : request.getScheme();
                return proto + "://" + host;
            }
        }
        return publicBaseUrl.endsWith("/") ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;
    }

    @GetMapping("/exito")
    @Transactional
    public RedirectView pagoExitoso(
            @RequestParam(value = "collection_id", required = false) String collectionId,
            @RequestParam(value = "collection_status", required = false) String collectionStatus,
            @RequestParam(value = "external_reference", required = false) String externalReference) {

        String orderIdParam = "";
        if ("approved".equals(collectionStatus) && externalReference != null) {
            try {
                if (externalReference.startsWith("LIVI_QR_TRAT_")) {
                    String[] parts = externalReference.split("_");
                    if (parts.length >= 4) {
                        Long tratId = Long.parseLong(parts[3]);
                        tratamientoRepository.findById(tratId).ifPresent(t -> {
                            boolean promoActiva = t.isPromoActiva();
                            int precioFinal = (promoActiva && t.getPrecioPromo() != null && t.getPrecioPromo() > 0)
                                    ? t.getPrecioPromo()
                                    : (t.getPrecio() != null ? t.getPrecio() : 0);
                            Venta ventaQr = new Venta();
                            ventaQr.setDetalle(t.getNombre() + " (QR LIVI)");
                            ventaQr.setMontoTotal((double) precioFinal);
                            ventaQr.setTotalPagado((double) precioFinal);
                            ventaQr.setMontoSpa((double) precioFinal);
                            ventaQr.setFechaHora(LocalDateTime.now());
                            ventaQr.setTipoPago("MERCADOPAGO");
                            ventaQr.setEstado("PAGADO");
                            ventaRepository.save(ventaQr);
                        });
                    }
                } else if (externalReference.contains("_VENTA_")) {
                    String[] parts = externalReference.split("_VENTA_");
                    if (parts[0].startsWith("CITA_")) {
                        Long idCita = Long.parseLong(parts[0].replace("CITA_", ""));
                        citaRepository.findById(idCita).ifPresent(c -> { c.setEstado("CONFIRMADO"); citaRepository.save(c); });
                        orderIdParam = "&order_id=" + idCita;
                    }
                    Long idVenta = Long.parseLong(parts[1]);
                    ventaRepository.findById(idVenta).ifPresent(v -> { v.setEstado("PAGADO"); ventaRepository.save(v); });
                } else if (externalReference.startsWith("VENTA_")) {
                    Long idVenta = Long.parseLong(externalReference.replace("VENTA_", ""));
                    ventaRepository.findById(idVenta).ifPresent(v -> { v.setEstado("PAGADO"); ventaRepository.save(v); });
                } else {
                    Long rawId = Long.parseLong(externalReference);
                    citaRepository.findById(rawId).ifPresent(c -> { c.setEstado("CONFIRMADO"); citaRepository.save(c); });
                    orderIdParam = "&order_id=" + rawId;
                }
            } catch (Exception e) {
                System.err.println("Error confirmando pago MP: " + e.getMessage());
            }
        }
        return new RedirectView("/catalogo?pago=exito" + orderIdParam);
    }

    // 🧾 ENDPOINT DE SUBIDA DE COMPROBANTES DE PAGO DESDE WIDGET CHAT
    @PostMapping("/subir-comprobante")
    public org.springframework.http.ResponseEntity<Map<String, Object>> subirComprobante(
            @RequestParam("file") org.springframework.web.multipart.MultipartFile file,
            @RequestParam(value = "nombre", required = false) String nombre,
            @RequestParam(value = "telefono", required = false) String telefono,
            @RequestParam(value = "citaId", required = false) Long citaId) {
        
        Map<String, Object> response = new HashMap<>();
        if (file.isEmpty()) {
            response.put("status", "ERROR");
            response.put("mensaje", "El archivo adjunto está vacío.");
            return org.springframework.http.ResponseEntity.badRequest().body(response);
        }
        
        try {
            String uploadDir = "uploads/comprobantes/";
            java.io.File dir = new java.io.File(uploadDir);
            if (!dir.exists()) {
                dir.mkdirs();
            }
            
            String originalFilename = file.getOriginalFilename();
            String extension = "";
            if (originalFilename != null && originalFilename.contains(".")) {
                extension = originalFilename.substring(originalFilename.lastIndexOf("."));
            }
            String newFilename = "comprobante_" + System.currentTimeMillis() + "_" + UUID.randomUUID().toString().substring(0, 8) + extension;
            java.nio.file.Path filePath = java.nio.file.Paths.get(uploadDir + newFilename);
            java.nio.file.Files.copy(file.getInputStream(), filePath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            
            if (citaId != null) {
                citaRepository.findById(citaId).ifPresent(c -> {
                    c.setEstado("VERIFICANDO_PAGO");
                    citaRepository.save(c);
                });
            }
            
            response.put("status", "OK");
            response.put("mensaje", "Comprobante recibido exitosamente.");
            response.put("archivoUrl", "/uploads/comprobantes/" + newFilename);
            return org.springframework.http.ResponseEntity.ok(response);
        } catch (Exception e) {
            e.printStackTrace();
            response.put("status", "ERROR");
            response.put("mensaje", "Error guardando el comprobante: " + e.getMessage());
            return org.springframework.http.ResponseEntity.internalServerError().body(response);
        }
    }
}

