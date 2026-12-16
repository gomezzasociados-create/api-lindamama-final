package com.gomezsystems.minierp.controller;

import com.gomezsystems.minierp.livi.model.PromoBroadcastMessage;
import com.gomezsystems.minierp.livi.service.PromoMediaService;
import com.gomezsystems.minierp.livi.service.SpaCatalogSyncService;
import com.gomezsystems.minierp.model.Tratamiento;
import com.gomezsystems.minierp.repository.TratamientoRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tratamientos")
public class TratamientoRestController {

    @Autowired
    private TratamientoRepository tratamientoRepo;

    @Autowired(required = false)
    private SpaCatalogSyncService spaCatalogSyncService;

    @Autowired(required = false)
    private PromoMediaService promoMediaService;

    @Autowired(required = false)
    private SimpMessagingTemplate broker;

    private void notificarLiviCatalogoActualizado() {
        try {
            if (spaCatalogSyncService != null) {
                spaCatalogSyncService.syncFromEasyPanel();
            }
            if (broker != null) {
                boolean auto = promoMediaService != null && promoMediaService.isAutoPromoMode();
                broker.convertAndSend(
                        "/topic/promo",
                        new PromoBroadcastMessage("PLAYLIST_UPDATED", auto, null, System.currentTimeMillis())
                );
            }
        } catch (Exception ignored) {
        }
    }

    // 1. RUTA PARA GUARDAR O EDITAR
    @PostMapping("/guardar")
    public ResponseEntity<Tratamiento> guardarTratamiento(@RequestBody Tratamiento tratamiento) {
        // El .save() hace la magia: si no tiene ID lo crea, si tiene ID lo actualiza
        Tratamiento guardado = tratamientoRepo.save(tratamiento);
        notificarLiviCatalogoActualizado();
        return ResponseEntity.ok(guardado);
    }

    // 2. RUTA PARA ELIMINAR INDIVIDUALMENTE
    @DeleteMapping("/borrar/{id}")
    public ResponseEntity<String> borrarTratamiento(@PathVariable Long id) {
        tratamientoRepo.deleteById(id);
        notificarLiviCatalogoActualizado();
        return ResponseEntity.ok("Servicio eliminado correctamente");
    }

    // 2.5 RUTA PARA BORRADO MASIVO
    @DeleteMapping("/borrar-todos")
    public ResponseEntity<String> borrarTodosLosTratamientos() {
        tratamientoRepo.deleteAll();
        notificarLiviCatalogoActualizado();
        return ResponseEntity.ok("Se ha borrado todo el catálogo de servicios.");
    }

    // 3. RUTA PARA SUBIDA MASIVA (CSV)
    @PostMapping("/upload-csv")
    public ResponseEntity<String> uploadCsv(@RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("El archivo está vacío");
        }
        try {
            java.io.Reader reader = new java.io.InputStreamReader(file.getInputStream(), java.nio.charset.StandardCharsets.UTF_8);
            Iterable<org.apache.commons.csv.CSVRecord> records = org.apache.commons.csv.CSVFormat.DEFAULT
                    .withFirstRecordAsHeader()
                    .withIgnoreHeaderCase()
                    .withTrim()
                    .parse(reader);

            int count = 0;
            for (org.apache.commons.csv.CSVRecord record : records) {
                // If ID is mapped and exists, we avoid inserting row
                Tratamiento t = new Tratamiento();

                t.setNombre(record.isMapped("TRATAMIENTO") ? record.get("TRATAMIENTO") : "Sin Nombre");
                t.setImagen(record.isMapped("IMAGEN") ? record.get("IMAGEN") : "");
                t.setDescripcion(record.isMapped("DESCRIPCION") ? record.get("DESCRIPCION") : "");

                if (record.isMapped("PRECIO SESION")) {
                    String precioStr = record.get("PRECIO SESION").replaceAll("[^0-9]", "");
                    t.setPrecio(precioStr.isEmpty() ? 0 : Integer.parseInt(precioStr));
                } else {
                    t.setPrecio(0);
                }

                if (record.isMapped("CANTIDAD SESIONES")) {
                    t.setCantidad(record.get("CANTIDAD SESIONES"));
                } else if (record.isMapped("CANTIDAD DE SESIONES")) {
                    t.setCantidad(record.get("CANTIDAD DE SESIONES") + " sesión(es)");
                } else {
                    t.setCantidad("1 sesión");
                }

                // Clasificación automática por palabras clave
                String nom = t.getNombre() != null ? t.getNombre().toLowerCase() : "";
                String dsc = t.getDescripcion() != null ? t.getDescripcion().toLowerCase() : "";
                if (nom.contains("facial") || dsc.contains("facial")) {
                    t.setCategoria("faciales");
                } else if (nom.contains("relaj") || dsc.contains("relaj")) {
                    t.setCategoria("relajantes");
                } else if (nom.contains("pack") || dsc.contains("pack")) {
                    t.setCategoria("pos-operatorios");
                } else {
                    t.setCategoria("reductivos");
                }

                tratamientoRepo.save(t);
                count++;
            }
            notificarLiviCatalogoActualizado();
            return ResponseEntity.ok("Se han importado " + count + " servicios exitosamente.");
        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.internalServerError().body("Error al procesar el archivo CSV: " + e.getMessage());
        }
    }

    // 4. RUTA PARA SUBIDA DE IMÁGENES DESDE COMPUTADORA O MÓVIL
    @PostMapping("/upload-imagen")
    public ResponseEntity<?> subirImagenTratamiento(@RequestParam("file") org.springframework.web.multipart.MultipartFile file) {
        if (file.isEmpty()) {
            return ResponseEntity.badRequest().body("El archivo está vacío");
        }
        try {
            java.io.File uploadDir = new java.io.File("uploads");
            if (!uploadDir.exists()) {
                uploadDir.mkdirs();
            }

            String extension = "";
            String originalFilename = file.getOriginalFilename();
            if (originalFilename != null && originalFilename.contains(".")) {
                extension = originalFilename.substring(originalFilename.lastIndexOf("."));
            }
            if (extension.isEmpty()) {
                extension = ".jpg";
            }
            String nuevoNombre = "servicio_" + System.currentTimeMillis() + extension;

            java.nio.file.Path rutaDestino = java.nio.file.Paths.get("uploads", nuevoNombre);
            java.nio.file.Files.copy(file.getInputStream(), rutaDestino, java.nio.file.StandardCopyOption.REPLACE_EXISTING);

            java.util.Map<String, String> response = new java.util.HashMap<>();
            response.put("imagenUrl", "/uploads/" + nuevoNombre);
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            e.printStackTrace();
            return ResponseEntity.status(500).body("Error al guardar la imagen: " + e.getMessage());
        }
    }
}
