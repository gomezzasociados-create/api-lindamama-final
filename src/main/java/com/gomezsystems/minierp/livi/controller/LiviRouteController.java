package com.gomezsystems.minierp.livi.controller;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LiviRouteController {

    private static void noCache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate, max-age=0");
        response.setHeader("Pragma", "no-cache");
    }

    @GetMapping({"/livi", "/livi/", "/livi/admin", "/livi/admin/"})
    public String forwardLiviSpaRoutes(HttpServletResponse response) {
        noCache(response);
        return "forward:/livi/index.html";
    }

    @GetMapping({"/premio", "/premio/", "/livi/premio", "/livi/premio/"})
    public String forwardLiviPrizePage(HttpServletResponse response) {
        noCache(response);
        return "forward:/livi/premio.html";
    }

    @GetMapping({"/livi/tv", "/livi/tv/"})
    public String forwardLiviTvTurbo(HttpServletResponse response) {
        noCache(response);
        return "forward:/livi/tv.html";
    }

    @GetMapping({"/confirmar", "/confirmar/"})
    public String forwardConfirmarPage(HttpServletResponse response) {
        noCache(response);
        return "forward:/confirmar.html";
    }
}
