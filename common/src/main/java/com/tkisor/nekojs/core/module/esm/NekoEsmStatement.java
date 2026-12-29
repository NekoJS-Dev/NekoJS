package com.tkisor.nekojs.core.module.esm;

public sealed interface NekoEsmStatement permits NekoEsmImportDecl, NekoEsmExportDecl {
    NekoEsmSpan span();

    record Specifier(String value, NekoEsmSpan span, NekoEsmSpan attributes, boolean requiresJson) {}

    Specifier request();

    default String specifier() {
        return request() == null ? null : request().value();
    }

    default NekoEsmSpan specifierSpan() {
        return request() == null ? null : request().span();
    }

    String raw();
}
