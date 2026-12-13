package com.tkisor.nekojs.api.catalog;

import com.tkisor.nekojs.probe.backend.typescript.AdapterAliasGenerator;
import com.tkisor.nekojs.api.AdapterInputShape;
import com.tkisor.nekojs.api.JSTypeAdapter;
import com.tkisor.nekojs.api.data.ConversionPrecedence;

import java.util.List;
import java.util.Optional;

/// In-memory catalog entry for a [JSTypeAdapter]: its target type, accepted input
/// shapes, conversion precedence and optional syntax documentation.
public record AdapterCatalogEntry(
        Class<?> targetType,
        List<AdapterInputShape> shapes,
        ConversionPrecedence precedence,
        Optional<String> syntaxDoc
) {
    public AdapterCatalogEntry {
        shapes = shapes == null ? List.of() : List.copyOf(shapes);
        syntaxDoc = syntaxDoc == null ? Optional.empty() : syntaxDoc;
    }
    public static AdapterCatalogEntry of(Class<?> targetType, ConversionPrecedence precedence) {
        return new AdapterCatalogEntry(targetType, List.of(), precedence, Optional.empty());
    }
}
