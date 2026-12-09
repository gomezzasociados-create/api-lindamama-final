package com.gomezsystems.minierp.livi.service;

import com.gomezsystems.minierp.livi.model.Emotion;
import com.gomezsystems.minierp.livi.model.GestureDefinition;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

@Service
public class GestureCatalogService {

    private final List<GestureDefinition> catalog = List.of(
            // ADORABLES
            new GestureDefinition("MEGA_KISS", "ADORABLE", "😘", "Beso Volador", Emotion.KISS, "BLOW_KISS", "CHIRP_KISS", 4000),
            new GestureDefinition("CORAZONES_LOVE", "ADORABLE", "😍", "Ojos de Corazón", Emotion.LOVE_IT, "LOVE_SIGN", "CHIRP_LOVE", 4200),
            new GestureDefinition("SONRISA_DULCE", "ADORABLE", "🥰", "Sonrisa Tierna", Emotion.HAPPY, "WAVE", "CHIRP_HAPPY", 3800),
            new GestureDefinition("TE_QUIERO", "ADORABLE", "🤟", "Señal Te Quiero", Emotion.LOVE_IT, "LOVE_SIGN", "CHIRP_LOVE", 4000),
            new GestureDefinition("DOBLE_VICTORIA_TIERNA", "ADORABLE", "✌️", "Doble Victoria Tierna", Emotion.HAPPY, "DOUBLE_VICTORY", "CHIRP_HAPPY", 4000),
            new GestureDefinition("ABRAZO_VIRTUAL", "ADORABLE", "🤗", "Saludo Doble Feliz", Emotion.HAPPY, "DOUBLE_WAVE", "CHIRP_HAPPY", 4200),
            new GestureDefinition("PERFECTO_CUTE", "ADORABLE", "👌", "Todo Perfecto", Emotion.HAPPY, "OK_SIGN", "CHIRP_HAPPY", 3600),
            new GestureDefinition("APLAUSO_TIERNO", "ADORABLE", "👏", "Aplauso Feliz", Emotion.LOVE_IT, "CLAP", "CHIRP_LOVE", 3800),

            // LOCOS
            new GestureDefinition("MAREO_COSMICO", "LOCO", "😵‍💫", "Mareo Cósmico", Emotion.DIZZY, "CRAZY_JAZZ", "CHIRP_DIZZY", 4200),
            new GestureDefinition("MANOS_LOCAS", "LOCO", "👐", "Manos de Jazz Locas", Emotion.SURPRISED, "CRAZY_JAZZ", "CHIRP_FUNNY", 3800),
            new GestureDefinition("MODO_ROCKSTAR", "LOCO", "🤘", "Rock & Roll", Emotion.WINK_TONGUE, "ROCK_ON", "CHIRP_FUNNY", 4000),
            new GestureDefinition("SHAKA_FIESTA", "LOCO", "🤙", "Shaka Buena Onda", Emotion.HAPPY, "SHAKA", "CHIRP_HAPPY", 3800),
            new GestureDefinition("FIESTA_DOBLE", "LOCO", "🥳", "Fiesta Total", Emotion.HAPPY, "DOUBLE_WAVE", "CHIRP_HAPPY", 4200),
            new GestureDefinition("EXPLOSION_SORPRESA", "LOCO", "🤯", "Sorpresa Extrema", Emotion.SURPRISED, "DOUBLE_VICTORY", "CHIRP_SURPRISE", 3800),
            new GestureDefinition("PUNO_ENERGIA", "LOCO", "✊", "¡Vamos Con Todo!", Emotion.HAPPY, "FIST_PUMP", "CHIRP_HAPPY", 3600),
            new GestureDefinition("LOCURA_BESO", "LOCO", "🤪", "Beso Travieso", Emotion.WINK_TONGUE, "BLOW_KISS", "CHIRP_KISS", 3800),

            // GRACIOSOS
            new GestureDefinition("LA_ROCA", "GRACIOSO", "🤨", "Ceja La Roca", Emotion.SASSY_BROW, "THUMBS_UP", "CHIRP_WINK", 4200),
            new GestureDefinition("LENGUITA_TRAVIESA", "GRACIOSO", "😜", "Lengüita + Victoria", Emotion.WINK_TONGUE, "VICTORY", "CHIRP_FUNNY", 4000),
            new GestureDefinition("GUINO_OK", "GRACIOSO", "😉", "Guiño Pícaro", Emotion.WINK_TONGUE, "OK_SIGN", "CHIRP_WINK", 3600),
            new GestureDefinition("IDEA_BRILLANTE", "GRACIOSO", "☝️", "¡Tengo una Idea!", Emotion.SURPRISED, "POINT", "CHIRP_SURPRISE", 3800),
            new GestureDefinition("CEJA_ROCK", "GRACIOSO", "🧐", "Ceja + Rock", Emotion.SASSY_BROW, "ROCK_ON", "CHIRP_WINK", 4000),
            new GestureDefinition("MAREO_LENGUA", "GRACIOSO", "😝", "Cara Loca + Pulgar", Emotion.DIZZY, "DOUBLE_THUMBS_UP", "CHIRP_DIZZY", 4000),
            new GestureDefinition("OVACION_COMICA", "GRACIOSO", "👏", "Ovación de Gala", Emotion.HAPPY, "CLAP", "CHIRP_HAPPY", 3800),
            new GestureDefinition("ALERTA_CHISME", "GRACIOSO", "😮", "¡Ojo al Dato!", Emotion.SURPRISED, "POINT", "CHIRP_SCAN", 3600),

            // MANOS
            new GestureDefinition("MANO_SALUDO", "MANOS", "👋", "Saludar con Mano", Emotion.HAPPY, "WAVE", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANOS_DOBLE_SALUDO", "MANOS", "🙌", "Saludar Dos Manos", Emotion.HAPPY, "DOUBLE_WAVE", "CHIRP_HAPPY", 4000),
            new GestureDefinition("MANO_VICTORIA", "MANOS", "✌️", "Victoria al Frente", Emotion.HAPPY, "VICTORY", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANOS_DOBLE_VICTORIA", "MANOS", "✌️", "Doble Victoria", Emotion.LOVE_IT, "DOUBLE_VICTORY", "CHIRP_LOVE", 4000),
            new GestureDefinition("MANO_TODO_BIEN", "MANOS", "👍", "Pulgar Todo Bien", Emotion.HAPPY, "THUMBS_UP", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANOS_DOBLE_PULGAR", "MANOS", "👍", "Doble Pulgar Arriba", Emotion.LOVE_IT, "DOUBLE_THUMBS_UP", "CHIRP_LOVE", 4000),
            new GestureDefinition("MANO_SHAKA", "MANOS", "🤙", "Gesto Shaka", Emotion.HAPPY, "SHAKA", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANO_ROCK", "MANOS", "🤘", "Gesto Rock", Emotion.WINK_TONGUE, "ROCK_ON", "CHIRP_FUNNY", 3800),
            new GestureDefinition("MANO_OK", "MANOS", "👌", "Gesto Perfecto OK", Emotion.HAPPY, "OK_SIGN", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANO_PUNO", "MANOS", "✊", "Puño de Ánimo", Emotion.HAPPY, "FIST_PUMP", "CHIRP_HAPPY", 3600),
            new GestureDefinition("MANO_APLAUSO", "MANOS", "👏", "Aplaudir", Emotion.HAPPY, "CLAP", "CHIRP_HAPPY", 3800),
            new GestureDefinition("MANO_JAZZ", "MANOS", "👐", "Manos Jazz Locas", Emotion.DIZZY, "CRAZY_JAZZ", "CHIRP_DIZZY", 4000),

            // NUEVOS EFECTOS GRAFICOS OCULARES & COQUETOS
            new GestureDefinition("OJOS_A_FUEGO", "LOCO", "🔥", "Ojos en Llamas", Emotion.FIRE_EYES, "ROCK_ON", "CHIRP_FUNNY", 4000),
            new GestureDefinition("FUEGO_ENERGIA", "LOCO", "🔥", "Modo Fuego Total", Emotion.FIRE_EYES, "FIST_PUMP", "CHIRP_HAPPY", 4000),
            new GestureDefinition("OJOS_LAGRIMOSOS", "ADORABLE", "🥺", "Ojitos Lagrimosos", Emotion.TEARY_EYES, "WAVE", "CHIRP_HAPPY", 4200),
            new GestureDefinition("PUCHERO_TIERNO", "GRACIOSO", "🥹", "Puchero Adorable", Emotion.TEARY_EYES, "CLAP", "CHIRP_HAPPY", 3800),
            new GestureDefinition("OJOS_ESTRELLA", "ADORABLE", "🤩", "Ojos de Estrella", Emotion.STAR_EYES, "DOUBLE_VICTORY", "CHIRP_LOVE", 4200),
            new GestureDefinition("ESTRELLA_BRILLANTE", "LOCO", "✨", "Deslumbrada", Emotion.STAR_EYES, "OK_SIGN", "CHIRP_HAPPY", 3800),
            new GestureDefinition("OJOS_HIPNOTICOS", "LOCO", "🌀", "Hipnosis Cósmica", Emotion.HYPNO_EYES, "CRAZY_JAZZ", "CHIRP_DIZZY", 4200),
            new GestureDefinition("OJOS_RELAJADOS", "ADORABLE", "😌", "Relajación Spa", Emotion.SLEEPY_EYES, "DOUBLE_WAVE", "CHIRP_HAPPY", 4000),
            new GestureDefinition("GUINO_COQUETO", "ADORABLE", "😉", "Guiño Coqueto", Emotion.BLUSH_WINK, "BLOW_KISS", "CHIRP_KISS", 4000),
            new GestureDefinition("OJOS_DIAMANTE", "ADORABLE", "💎", "Ojos de Diamante", Emotion.DIAMOND_EYES, "VICTORY", "CHIRP_LOVE", 4000),
            new GestureDefinition("PICADA_LENGUITA", "GRACIOSO", "😜", "Picada + Estrella + Lengua", Emotion.SPARKLE_WINK, "SHAKA", "CHIRP_FUNNY", 4200),
            new GestureDefinition("GATITA_COQUETA", "ADORABLE", "😺", "Ojitos de Gatita", Emotion.CAT_EYES, "LOVE_SIGN", "CHIRP_KISS", 4000),
            new GestureDefinition("LASER_SHOW_PARTY", "LOCO", "🪩", "16. Laser Show Fiesta", Emotion.LASER_PARTY, "DOUBLE_WAVE", "CHIRP_FUNNY", 5000),
            new GestureDefinition("BATERIA_BAJA", "GRACIOSO", "🪫", "20. Batería Baja", Emotion.LOW_BATTERY, "NONE", "CHIRP_DIZZY", 4500)
    );

    public List<GestureDefinition> listAll() {
        return catalog;
    }

    public Optional<GestureDefinition> findById(String id) {
        if (id == null) return Optional.empty();
        return catalog.stream().filter(g -> g.id().equalsIgnoreCase(id.trim())).findFirst();
    }

    public GestureDefinition pickRandom(String category) {
        List<GestureDefinition> pool = (category == null || category.isBlank())
                ? catalog
                : catalog.stream().filter(g -> g.category().equalsIgnoreCase(category.trim())).toList();
        if (pool.isEmpty()) {
            pool = catalog;
        }
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }
}
