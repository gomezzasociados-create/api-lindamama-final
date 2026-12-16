package com.gomezsystems.minierp.livi.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
public class LiviRouteController {

    @GetMapping({"/livi", "/livi/", "/livi/admin", "/livi/admin/", "/livi/premio", "/livi/premio/", "/premio", "/premio/"})
    public String forwardLiviSpaRoutes() {
        return "forward:/livi/index.html";
    }

    @GetMapping({"/livi/tv", "/livi/tv/"})
    public String forwardLiviTvTurbo() {
        return "forward:/livi/tv.html";
    }

    @GetMapping({"/confirmar", "/confirmar/"})
    public String forwardConfirmarPage() {
        return "forward:/confirmar.html";
    }
}
