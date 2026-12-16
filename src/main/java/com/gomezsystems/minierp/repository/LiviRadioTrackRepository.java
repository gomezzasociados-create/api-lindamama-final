package com.gomezsystems.minierp.repository;

import com.gomezsystems.minierp.model.LiviRadioTrack;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LiviRadioTrackRepository extends JpaRepository<LiviRadioTrack, Long> {
    List<LiviRadioTrack> findAllByOrderByCreatedAtDesc();
    Optional<LiviRadioTrack> findByTrackId(String trackId);
    boolean existsByTrackId(String trackId);
}
