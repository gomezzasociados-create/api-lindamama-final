package com.gomezsystems.minierp.controller;

import com.gomezsystems.minierp.model.Cliente;
import com.gomezsystems.minierp.repository.ClienteRepository;
import com.gomezsystems.minierp.repository.CitaRepository;
import com.gomezsystems.minierp.repository.VentaRepository;
import com.gomezsystems.minierp.service.ClienteService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@RestController
@RequestMapping("/api/clientes")
public class ClienteRestController {

    @Autowired
    private ClienteRepository clienteRepository;

    @Autowired
    private ClienteService clienteService;

    @Autowired
    private CitaRepository citaRepository;

    @Autowired
    private VentaRepository ventaRepository;

    // 1. Obtener todos los clientes ordenados alfabéticamente
    @GetMapping
    public List<Cliente> obtenerClientes(@RequestParam(value = "q", required = false) String query) {
        if (query != null && !query.trim().isEmpty()) {
            return clienteService.buscarClientes(query);
        }
        return clienteService.listarClientesOrdenados();
    }

    // 2. Guardar o Actualizar blindado (Soporta tanto /api/clientes/guardar como POST /api/clientes)
    @PostMapping({"/guardar", ""})
    public Cliente guardarCliente(@RequestBody Cliente nuevoCliente) {
        return clienteService.guardarOActualizarBlindado(nuevoCliente);
    }

    // 3. Borrar (Coincide con /api/clientes/borrar/{id})
    @DeleteMapping("/borrar/{id}")
    @Transactional
    public ResponseEntity<String> borrarCliente(@PathVariable Long id) {
        if (clienteRepository.existsById(id)) {
            citaRepository.desasociarCliente(id);
            ventaRepository.desasociarCliente(id);
            clienteRepository.deleteById(id);
            return ResponseEntity.ok("Cliente eliminado con éxito");
        }
        return ResponseEntity.badRequest().body("No se encontró el cliente");
    }
}
