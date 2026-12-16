package com.gomezsystems.minierp.livi.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gomezsystems.minierp.livi.model.MusicTrack;
import com.gomezsystems.minierp.livi.model.RadioStateDto;
import com.gomezsystems.minierp.model.LiviRadioTrack;
import com.gomezsystems.minierp.repository.LiviRadioTrackRepository;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class RadioStationService {

    private static final Logger log = LoggerFactory.getLogger(RadioStationService.class);

    private final Path musicDir;
    private final Path stateFile;
    private final ObjectMapper mapper;

    private final CopyOnWriteArrayList<MusicTrack> tracks = new CopyOnWriteArrayList<>();
    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicInteger normalVolume = new AtomicInteger(78);
    private final AtomicInteger duckVolume = new AtomicInteger(15);
    private final AtomicReference<String> currentTrackId = new AtomicReference<>("");

    @Autowired(required = false)
    private LiviRadioTrackRepository radioTrackRepository;

    public RadioStationService(
            ObjectMapper mapper,
            @Value("${robot.music-dir:uploads/livi-music}") String musicDirPath
    ) {
        this.mapper = mapper;
        this.musicDir = Paths.get(musicDirPath).toAbsolutePath().normalize();
        this.stateFile = this.musicDir.resolve("radio.json");
    }

    @PostConstruct
    private void initRadioLibrary() {
        try {
            Files.createDirectories(musicDir);
        } catch (Exception ignored) {
        }

        // 1. Cargar pistas permanentes desde PostgreSQL (principalmente enlaces de YouTube)
        if (radioTrackRepository != null) {
            try {
                List<LiviRadioTrack> dbTracks = radioTrackRepository.findAllByOrderByCreatedAtDesc();
                for (LiviRadioTrack row : dbTracks) {
                    tracks.add(new MusicTrack(
                            row.getTrackId(),
                            row.getTitle(),
                            row.getSourceType(),
                            row.getUrl(),
                            row.isActive()
                    ));
                }
                if (!tracks.isEmpty()) {
                    log.info("Cargadas {} pistas de radio (YouTube/MP3) desde PostgreSQL.", tracks.size());
                }
            } catch (Exception ex) {
                log.warn("No se pudo leer livi_radio_track desde PostgreSQL: {}", ex.getMessage());
            }
        }

        // 2. Combinar con radio.json si existe (y migrar enlaces YouTube faltantes a PostgreSQL)
        try {
            if (Files.exists(stateFile)) {
                RadioStateDto loaded = mapper.readValue(stateFile.toFile(), RadioStateDto.class);
                if (loaded != null) {
                    enabled.set(loaded.enabled());
                    normalVolume.set(clampVol(loaded.normalVolume()));
                    duckVolume.set(clampVol(loaded.duckVolume()));
                    if (loaded.currentTrackId() != null && !loaded.currentTrackId().isBlank()) {
                        currentTrackId.set(loaded.currentTrackId());
                    }
                    if (loaded.tracks() != null) {
                        for (MusicTrack t : loaded.tracks()) {
                            boolean exists = tracks.stream().anyMatch(x -> x.id().equals(t.id()));
                            if (!exists) {
                                tracks.add(t);
                                if ("YOUTUBE".equalsIgnoreCase(t.sourceType())) {
                                    persistTrackToDb(t);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception ex) {
            log.warn("No se pudo leer radio.json previo ({}), continuando.", ex.getMessage());
        }

        // 3. Si no hay ninguna pista, precargar MP3 locales base
        if (tracks.isEmpty()) {
            preloadLocalRepoMp3("c:/proyectos/RAICES/src/main/resources/static/audio_fondo_menu.mp3", "Raíces — Ambiente Botánico");
            preloadLocalRepoMp3("c:/proyectos/LINDA MAMÁ SPA/src/main/resources/static/spa-music.mp3", "Linda Mamá Spa — Relax 1");
            preloadLocalRepoMp3("c:/proyectos/LINDA MAMÁ SPA/src/main/resources/static/spa-music2.mp3", "Linda Mamá Spa — Relax 2");
            preloadLocalRepoMp3("c:/proyectos/LINDA MAMÁ SPA/src/main/resources/static/spa-music3.mp3", "Linda Mamá Spa — Relax 3");
            preloadLocalRepoMp3("c:/proyectos/LINDA MAMÁ SPA/src/main/resources/static/spa-music4.mp3", "Linda Mamá Spa — Relax 4");
        }

        if (currentTrackId.get().isBlank() && !tracks.isEmpty()) {
            currentTrackId.set(tracks.get(0).id());
        }
        saveStateQuietly();
    }

    private void persistTrackToDb(MusicTrack track) {
        if (radioTrackRepository == null || track == null) return;
        try {
            Optional<LiviRadioTrack> existing = radioTrackRepository.findByTrackId(track.id());
            if (existing.isPresent()) {
                LiviRadioTrack entity = existing.get();
                entity.setTitle(track.title());
                entity.setSourceType(track.sourceType());
                entity.setUrl(track.url());
                entity.setActive(track.active());
                radioTrackRepository.save(entity);
            } else {
                radioTrackRepository.save(new LiviRadioTrack(
                        track.id(),
                        track.title(),
                        track.sourceType(),
                        track.url(),
                        track.active(),
                        System.currentTimeMillis()
                ));
            }
        } catch (Exception ex) {
            log.warn("No se pudo guardar pista {} en PostgreSQL: {}", track.id(), ex.getMessage());
        }
    }

    private void deleteTrackFromDb(String trackId) {
        if (radioTrackRepository == null || trackId == null) return;
        try {
            radioTrackRepository.findByTrackId(trackId).ifPresent(radioTrackRepository::delete);
        } catch (Exception ex) {
            log.warn("No se pudo eliminar pista {} de PostgreSQL: {}", trackId, ex.getMessage());
        }
    }

    private void preloadLocalRepoMp3(String sourcePath, String title) {
        try {
            Path src = Paths.get(sourcePath);
            if (!Files.exists(src)) return;
            String fileName = src.getFileName().toString();
            Path dest = musicDir.resolve(fileName).normalize();
            Files.copy(src, dest, StandardCopyOption.REPLACE_EXISTING);
            tracks.add(new MusicTrack(
                    "preset-" + UUID.randomUUID().toString().substring(0, 6),
                    title,
                    "MP3",
                    "/api/radio/files/" + fileName,
                    true
            ));
        } catch (Exception ex) {
            log.debug("No se pudo precargar {}: {}", sourcePath, ex.getMessage());
        }
    }

    public RadioStateDto getState() {
        return new RadioStateDto(
                enabled.get(),
                normalVolume.get(),
                duckVolume.get(),
                currentTrackId.get(),
                new ArrayList<>(tracks)
        );
    }

    public MusicTrack uploadMp3(MultipartFile file, String title) throws IOException {
        Files.createDirectories(musicDir);
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "track.mp3";
        String ext = ".mp3";
        int dot = original.lastIndexOf('.');
        if (dot >= 0) ext = original.substring(dot).toLowerCase();

        String safeFile = UUID.randomUUID().toString().substring(0, 10) + ext;
        Path target = musicDir.resolve(safeFile).normalize();
        Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);

        String cleanTitle = (title == null || title.isBlank()) ? original.replaceFirst("\\.[^.]+$", "") : title.trim();
        MusicTrack track = new MusicTrack(
                "mp3-" + UUID.randomUUID().toString().substring(0, 8),
                cleanTitle,
                "MP3",
                "/api/radio/files/" + safeFile,
                true
        );
        tracks.add(0, track);
        currentTrackId.set(track.id());
        saveStateQuietly();
        return track;
    }

    public MusicTrack addYoutubeUrl(String url, String title) {
        String cleanUrl = url == null ? "" : url.trim();
        String cleanTitle = (title == null || title.isBlank()) ? "YouTube Radio Mix" : title.trim();
        MusicTrack track = new MusicTrack(
                "yt-" + UUID.randomUUID().toString().substring(0, 8),
                cleanTitle,
                "YOUTUBE",
                cleanUrl,
                true
        );
        tracks.add(0, track);
        currentTrackId.set(track.id());
        persistTrackToDb(track);
        saveStateQuietly();
        return track;
    }

    public RadioStateDto updateConfig(Boolean nextEnabled, Integer nextNormalVol, Integer nextDuckVol, String nextTrackId) {
        if (nextEnabled != null) enabled.set(nextEnabled);
        if (nextNormalVol != null) normalVolume.set(clampVol(nextNormalVol));
        if (nextDuckVol != null) duckVolume.set(clampVol(nextDuckVol));
        if (nextTrackId != null && !nextTrackId.isBlank()) {
            currentTrackId.set(nextTrackId.trim());
        } else if (currentTrackId.get().isBlank() && !tracks.isEmpty()) {
            currentTrackId.set(tracks.get(0).id());
        }
        saveStateQuietly();
        return getState();
    }

    public RadioStateDto nextTrack() {
        List<MusicTrack> active = tracks.stream().filter(MusicTrack::active).toList();
        if (active.isEmpty()) {
            currentTrackId.set("");
            saveStateQuietly();
            return getState();
        }
        String curr = currentTrackId.get();
        int idx = -1;
        for (int i = 0; i < active.size(); i++) {
            if (active.get(i).id().equals(curr)) {
                idx = i;
                break;
            }
        }
        MusicTrack next = active.get((idx + 1) % active.size());
        currentTrackId.set(next.id());
        saveStateQuietly();
        return getState();
    }

    public Optional<MusicTrack> toggleTrack(String id) {
        for (int i = 0; i < tracks.size(); i++) {
            MusicTrack curr = tracks.get(i);
            if (curr.id().equals(id)) {
                MusicTrack updated = curr.withActive(!curr.active());
                tracks.set(i, updated);
                persistTrackToDb(updated);
                saveStateQuietly();
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    public boolean deleteTrack(String id) {
        Optional<MusicTrack> found = tracks.stream().filter(t -> t.id().equals(id)).findFirst();
        if (found.isEmpty()) return false;
        MusicTrack item = found.get();
        tracks.removeIf(t -> t.id().equals(id));
        deleteTrackFromDb(id);
        if ("MP3".equals(item.sourceType()) && item.url().startsWith("/api/radio/files/")) {
            String fname = item.url().substring("/api/radio/files/".length());
            try {
                Files.deleteIfExists(musicDir.resolve(fname).normalize());
            } catch (IOException ignored) {
            }
        }
        if (id.equals(currentTrackId.get())) {
            currentTrackId.set(tracks.stream().filter(MusicTrack::active).map(MusicTrack::id).findFirst().orElse(""));
        }
        saveStateQuietly();
        return true;
    }

    public Path resolveAudioFile(String filename) {
        return musicDir.resolve(Paths.get(filename).getFileName().toString()).normalize();
    }

    private static int clampVol(int v) {
        return Math.max(0, Math.min(100, v));
    }

    private synchronized void saveStateQuietly() {
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(stateFile.toFile(), getState());
        } catch (IOException ex) {
            log.warn("Error guardando radio.json: {}", ex.getMessage());
        }
    }
}
