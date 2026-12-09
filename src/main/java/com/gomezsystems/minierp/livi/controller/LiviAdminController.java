package com.gomezsystems.minierp.livi.controller;

import com.gomezsystems.minierp.livi.service.LiviAdminAssistantService;
import com.gomezsystems.minierp.livi.service.LiviAdminAssistantService.AdminLiviResponse;
import com.gomezsystems.minierp.model.ConfiguracionSeguridad;
import com.gomezsystems.minierp.model.Usuario;
import com.gomezsystems.minierp.repository.ConfiguracionSeguridadRepository;
import com.gomezsystems.minierp.repository.UsuarioRepository;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/admin/livi")
public class LiviAdminController {

    private final LiviAdminAssistantService adminAssistant;

    @Autowired
    private UsuarioRepository usuarioRepository;

    @Autowired
    private ConfiguracionSeguridadRepository configuracionSeguridadRepository;

    public LiviAdminController(LiviAdminAssistantService adminAssistant) {
        this.adminAssistant = adminAssistant;
    }

    @GetMapping("/auth-check")
    public ResponseEntity<?> checkAuth(HttpSession session) {
        return ResponseEntity.ok(Map.of("authorized", true, "adminUser", resolveAdminName(session)));
    }

    @PostMapping("/ask")
    public ResponseEntity<?> askLiviAdmin(
            @RequestBody Map<String, Object> body,
            HttpSession session
    ) {
        String admin = resolveAdminName(session);
        String instruction = body != null && body.get("instruction") != null ? String.valueOf(body.get("instruction")) : "";
        boolean speakOnTotem = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("speakOnTotem", "false")));

        AdminLiviResponse resp = adminAssistant.processAdminInstruction(instruction, speakOnTotem, admin);
        return ResponseEntity.ok(resp);
    }

    @PostMapping("/confirm")
    public ResponseEntity<?> confirmLiviAction(
            @RequestBody Map<String, Object> body
    ) {
        String token = body != null && body.get("token") != null ? String.valueOf(body.get("token")) : "";
        return ResponseEntity.ok(adminAssistant.confirmPendingAction(token));
    }

    private String resolveAdminName(HttpSession session) {
        if (session != null && session.getAttribute("ADMIN_USER") != null) {
            return String.valueOf(session.getAttribute("ADMIN_USER"));
        }
        return "Admin Spa";
    }
}
