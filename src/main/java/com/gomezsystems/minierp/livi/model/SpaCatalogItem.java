package com.gomezsystems.minierp.livi.model;

public record SpaCatalogItem(
        String id,
        String nombre,
        int precio,
        boolean enPromocion,
        String imagen,
        String descripcion,
        String qrUrl
) {
}
