package com.gomezsystems.minierp.controller;

import com.gomezsystems.minierp.model.Cita;
import com.gomezsystems.minierp.model.Cliente;
import com.gomezsystems.minierp.repository.CitaRepository;
import com.gomezsystems.minierp.service.ClienteService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/citas")
public class CitaRestController {

    @Autowired
    private CitaRepository citaRepository;

    @Autowired
    private ClienteService clienteService;

    @GetMapping
    public List<Cita> listarCitas() {
        return citaRepository.findAll();
    }

    @PostMapping
    @Transactional
    public Cita guardarCita(@RequestBody Cita cita) {
        if (cita.getCliente() != null) {
            Cliente cliReq = cita.getCliente();
            Cliente clienteResuelto = clienteService.resolverORegistrarCliente(
                    cliReq.getId(),
                    cliReq.getNombre(),
                    cliReq.getTelefono(),
                    cliReq.getCorreo()
            );
            cita.setCliente(clienteResuelto);
        }
        if (cita.getEstado() == null || cita.getEstado().trim().isEmpty()) {
            cita.setEstado("AGENDADA");
        }
        return citaRepository.save(cita);
    }
}
