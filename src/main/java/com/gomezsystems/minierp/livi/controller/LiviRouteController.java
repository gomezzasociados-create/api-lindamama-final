package com.gomezsystems.minierp.livi.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LiviRouteController {

    @GetMapping({"/livi", "/livi/", "/livi/admin", "/livi/admin/", "/livi/premio", "/livi/premio/"})
    public String forwardLiviSpaRoutes() {
        return "forward:/livi/index.html";
    }

    @GetMapping({"/confirmar", "/confirmar/"})
    public String forwardConfirmarPage() {
        return "forward:/confirmar.html";
    }

    @GetMapping({"/confirmar-qr", "/confirmar-qr/"})
    public String forwardConfirmarQrPage() {
        return "forward:/confirmar-qr.html";
    }
}
