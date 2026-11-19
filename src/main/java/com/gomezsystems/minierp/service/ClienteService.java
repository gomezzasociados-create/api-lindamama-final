package com.gomezsystems.minierp.service;

import com.gomezsystems.minierp.model.Cliente;
import com.gomezsystems.minierp.repository.ClienteRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

@Service
public class ClienteService {

    @Autowired
    private ClienteRepository clienteRepository;

    /**
     * Lista todos los clientes ordenados alfabéticamente (ignorando mayúsculas/tildes)
     */
    public List<Cliente> listarClientesOrdenados() {
        List<Cliente> todos = clienteRepository.findAll();
        todos.sort(Comparator.comparing(
                c -> normalizarTexto(c.getNombre()),
                Comparator.nullsLast(String::compareTo)
        ));
        return todos;
    }

    /**
     * Guarda, actualiza o fusiona un cliente de forma blindada desde cualquier canal:
     * (CRM Admin, Agenda, POS, Catálogo Web, Kardex o Vista CRM).
     * - Si trae ID válido: actualiza el registro existente sin sobrescribir ni borrar kardexJson, notas, etc.
     * - Si NO trae ID: verifica si ya existe una clienta con el mismo teléfono válido o el mismo nombre exacto,
     *   para evitar duplicados y enriquecer su ficha existente. Si no existe, la crea limpia.
     */
    @Transactional
    public Cliente guardarOActualizarBlindado(Cliente datos) {
        if (datos == null) {
            throw new IllegalArgumentException("Datos de cliente nulos");
        }

        String nombreLimpio = limpiarTexto(datos.getNombre());
        String telefonoLimpio = limpiarTexto(datos.getTelefono());
        String correoLimpio = limpiarTexto(datos.getCorreo());
        String cumpleLimpio = limpiarTexto(datos.getCumpleanos());
        String notasLimpias = limpiarTexto(datos.getNotasMedicas());
        String historialLimpio = limpiarTexto(datos.getHistorialCompras());
        String kardexLimpio = limpiarTexto(datos.getKardexJson());

        Cliente destino = null;

        // 1. Si viene con ID explícito, buscar por ID
        if (datos.getId() != null) {
            destino = clienteRepository.findById(datos.getId()).orElse(null);
        }

        // 2. Si no viene con ID (nuevo ingreso desde POS, Web, Agenda o CRM), buscar coincidencia inteligente
        if (destino == null) {
            destino = buscarCoincidenciaExistente(nombreLimpio, telefonoLimpio);
        }

        // 3. Si encontramos el cliente existente, fusionamos sin perder información previa
        if (destino != null) {
            if (!nombreLimpio.isEmpty() && !esNombreGenerico(nombreLimpio)) {
                destino.setNombre(nombreLimpio);
            } else if (destino.getNombre() == null || destino.getNombre().trim().isEmpty()) {
                destino.setNombre(!nombreLimpio.isEmpty() ? nombreLimpio : "Clienta Spa");
            }

            if (esTelefonoValido(telefonoLimpio)) {
                destino.setTelefono(telefonoLimpio);
            } else if (destino.getTelefono() == null || destino.getTelefono().trim().isEmpty()) {
                destino.setTelefono(!telefonoLimpio.isEmpty() ? telefonoLimpio : "---");
            }

            if (!correoLimpio.isEmpty()) {
                destino.setCorreo(correoLimpio);
            }
            if (!cumpleLimpio.isEmpty()) {
                destino.setCumpleanos(cumpleLimpio);
            }
            // Si vienen notas médicas explícitas (o en edición), actualizarlas
            if (datos.getNotasMedicas() != null && (!notasLimpias.isEmpty() || datos.getId() != null)) {
                destino.setNotasMedicas(notasLimpias);
            }
            if (datos.getHistorialCompras() != null && (!historialLimpio.isEmpty() || datos.getId() != null)) {
                destino.setHistorialCompras(historialLimpio);
            }
            if (!kardexLimpio.isEmpty()) {
                destino.setKardexJson(kardexLimpio);
            }
            if (datos.getDeudaActiva() != null && datos.getId() != null) {
                destino.setDeudaActiva(datos.getDeudaActiva());
            } else if (destino.getDeudaActiva() == null) {
                destino.setDeudaActiva(0.0);
            }

            return clienteRepository.save(destino);
        }

        // 4. Si es un cliente completamente nuevo
        Cliente nuevo = new Cliente();
        nuevo.setNombre(!nombreLimpio.isEmpty() ? nombreLimpio : "Clienta Spa");
        nuevo.setTelefono(!telefonoLimpio.isEmpty() ? telefonoLimpio : "---");
        nuevo.setCorreo(!correoLimpio.isEmpty() ? correoLimpio : null);
        nuevo.setCumpleanos(!cumpleLimpio.isEmpty() ? cumpleLimpio : null);
        nuevo.setNotasMedicas(!notasLimpias.isEmpty() ? notasLimpias : null);
        nuevo.setHistorialCompras(!historialLimpio.isEmpty() ? historialLimpio : null);
        nuevo.setKardexJson(!kardexLimpio.isEmpty() ? kardexLimpio : null);
        nuevo.setDeudaActiva(datos.getDeudaActiva() != null ? datos.getDeudaActiva() : 0.0);

        return clienteRepository.save(nuevo);
    }

    /**
     * Método auxiliar para resolver o registrar un cliente a partir de ID opcional + nombre/teléfono/correo
     */
    @Transactional
    public Cliente resolverORegistrarCliente(Long clienteId, String nombre, String telefono, String correo) {
        if (clienteId != null) {
            Cliente porId = clienteRepository.findById(clienteId).orElse(null);
            if (porId != null) {
                // Enriquecer teléfono o correo si la ficha no los tenía y ahora sí vienen
                boolean modificado = false;
                String telLimpio = limpiarTexto(telefono);
                String mailLimpio = limpiarTexto(correo);
                if (esTelefonoValido(telLimpio) && !esTelefonoValido(porId.getTelefono())) {
                    porId.setTelefono(telLimpio);
                    modificado = true;
                }
                if (!mailLimpio.isEmpty() && (porId.getCorreo() == null || porId.getCorreo().trim().isEmpty())) {
                    porId.setCorreo(mailLimpio);
                    modificado = true;
                }
                return modificado ? clienteRepository.save(porId) : porId;
            }
        }

        Cliente temp = new Cliente();
        temp.setNombre(nombre);
        temp.setTelefono(telefono);
        temp.setCorreo(correo);
        return guardarOActualizarBlindado(temp);
    }

    /**
     * Buscador tolerante a mayúsculas, tildes y formatos de teléfono
     */
    public List<Cliente> buscarClientes(String query) {
        List<Cliente> todos = listarClientesOrdenados();
        if (query == null || query.trim().isEmpty()) {
            return todos;
        }
        String qNorm = normalizarTexto(query);
        String qDigitos = extraerUltimosDigitosTelefono(query);

        List<Cliente> empiezan = new ArrayList<>();
        List<Cliente> contienen = new ArrayList<>();

        for (Cliente c : todos) {
            String nomNorm = normalizarTexto(c.getNombre());
            String telNorm = limpiarTexto(c.getTelefono()).toLowerCase();
            String telDigitos = extraerUltimosDigitosTelefono(c.getTelefono());

            boolean matchEmpieza = !qNorm.isEmpty() && nomNorm.startsWith(qNorm);
            boolean matchContiene = (!qNorm.isEmpty() && (nomNorm.contains(qNorm) || telNorm.contains(qNorm)))
                    || (!qDigitos.isEmpty() && qDigitos.length() >= 3 && telDigitos.contains(qDigitos));

            if (matchEmpieza) {
                empiezan.add(c);
            } else if (matchContiene) {
                contienen.add(c);
            }
        }

        List<Cliente> resultado = new ArrayList<>(empiezan.size() + contienen.size());
        resultado.addAll(empiezan);
        resultado.addAll(contienen);
        return resultado;
    }

    private Cliente buscarCoincidenciaExistente(String nombre, String telefono) {
        String nomNorm = normalizarTexto(nombre);
        String telDigitos = extraerUltimosDigitosTelefono(telefono);
        boolean tieneTelValido = telDigitos.length() >= 8;
        boolean tieneNombreValido = !nomNorm.isEmpty() && !esNombreGenerico(nombre);

        if (!tieneTelValido && !tieneNombreValido) {
            return null;
        }

        List<Cliente> todos = clienteRepository.findAll();

        // 1. Prioridad: mismo nombre normalizado exacto
        if (tieneNombreValido) {
            for (Cliente c : todos) {
                String cNomNorm = normalizarTexto(c.getNombre());
                if (nomNorm.equals(cNomNorm)) {
                    // Si ambos tienen teléfono válido pero son teléfonos distintos, verificar si es la misma persona
                    String cTelDigitos = extraerUltimosDigitosTelefono(c.getTelefono());
                    if (!tieneTelValido || cTelDigitos.length() < 8 || cTelDigitos.equals(telDigitos)) {
                        return c;
                    }
                }
            }
        }

        // 2. Si el teléfono tiene al menos 8 dígitos (ej. 9XXXXXXXX) y el nombre también coincide o el nombre nuevo es genérico
        if (tieneTelValido) {
            for (Cliente c : todos) {
                String cTelDigitos = extraerUltimosDigitosTelefono(c.getTelefono());
                if (cTelDigitos.length() >= 8 && cTelDigitos.equals(telDigitos)) {
                    String cNomNorm = normalizarTexto(c.getNombre());
                    if (!tieneNombreValido || cNomNorm.equals(nomNorm) || esNombreGenerico(c.getNombre())) {
                        return c;
                    }
                }
            }
        }

        return null;
    }

    private String limpiarTexto(String str) {
        if (str == null) return "";
        return str.trim().replaceAll("\\s+", " ");
    }

    private boolean esNombreGenerico(String nombre) {
        if (nombre == null) return true;
        String n = normalizarTexto(nombre);
        return n.isEmpty() || n.equals("cliente web") || n.equals("cliente general") || n.equals("clienta spa") || n.equals("sin nombre") || n.equals("---");
    }

    private boolean esTelefonoValido(String tel) {
        if (tel == null) return false;
        String t = tel.trim();
        if (t.isEmpty() || t.equals("---") || t.equalsIgnoreCase("sin tel")) return false;
        String digitos = t.replaceAll("\\D", "");
        return digitos.length() >= 7;
    }

    private String extraerUltimosDigitosTelefono(String tel) {
        if (tel == null) return "";
        String digitos = tel.replaceAll("\\D", "");
        if (digitos.length() > 9) {
            return digitos.substring(digitos.length() - 9);
        }
        return digitos;
    }

    public static String normalizarTexto(String input) {
        if (input == null) return "";
        String normalized = Normalizer.normalize(input.trim().toLowerCase(), Normalizer.Form.NFD);
        return normalized.replaceAll("\\p{InCombiningDiacriticalMarks}+", "").replaceAll("\\s+", " ");
    }
}
