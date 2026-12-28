package com.tkisor.nekojs.core.module;

import com.tkisor.nekojs.core.compiler.NekoModuleMode;
import com.tkisor.nekojs.core.compiler.frontend.Compilation.Finding;
import com.tkisor.nekojs.core.module.cjs.CjsModuleRecord;
import com.tkisor.nekojs.core.module.esm.NekoEsmModuleAst;

import java.util.List;

/// A prepared module snapshot for resolution and execution. The constructor keeps an
/// explicit cache key or derives one from normalized inputs when the key is null or blank.
public record NekoPreparedModule(
        /** Language id, such as {@code javascript}, {@code typescript}, {@code python} or {@code legacy:<ext>}. */
        String languageId,
        /** Source path used for preparation, the origin for diagnostics; null for synthetic modules. */
        String sourcePath,
        String code,
        String sourceMap,
        NekoModuleMode mode,
        NekoEsmModuleAst esmAst,
        CjsModuleRecord cjsRecord,
        int prependedLineCount,
        String cacheKey,
        String diagnosticSourceMap,
        List<Finding> compilerFindings
) {
    public NekoPreparedModule(String languageId, String sourcePath, String code, String sourceMap,
                              NekoModuleMode mode, NekoEsmModuleAst esmAst, CjsModuleRecord cjsRecord,
                              int prependedLineCount, String cacheKey) {
        this(languageId, sourcePath, code, sourceMap, mode, esmAst, cjsRecord, prependedLineCount, cacheKey, sourceMap);
    }

    public NekoPreparedModule(String languageId, String sourcePath, String code, String sourceMap,
                              NekoModuleMode mode, NekoEsmModuleAst esmAst, CjsModuleRecord cjsRecord,
                              int prependedLineCount, String cacheKey, String diagnosticSourceMap) {
        this(languageId, sourcePath, code, sourceMap, mode, esmAst, cjsRecord,
                prependedLineCount, cacheKey, diagnosticSourceMap, List.of());
    }

    NekoPreparedModule withPreparationIdentity(String bindKey, String diagnosticMap, List<Finding> findings) {
        return new NekoPreparedModule(languageId, sourcePath, code, sourceMap, mode, esmAst, cjsRecord,
                prependedLineCount, NekoModuleHash.sha256(cacheKey + "\0" + bindKey), diagnosticMap, findings);
    }

    public NekoPreparedModule {
        compilerFindings = List.copyOf(compilerFindings);
        languageId = languageId == null || languageId.isBlank() ? "unknown" : languageId;
        if (code == null) {
            code = "";
        }
        if (mode == null) {
            mode = NekoModuleMode.COMMONJS;
        }
        prependedLineCount = Math.max(0, prependedLineCount);
        if (cacheKey == null || cacheKey.isBlank()) {
            cacheKey = stableCacheKey(sourcePath, languageId, mode, code, sourceMap);
        }
    }

    /// Includes the normalized source path so identical code at different paths can be cached separately.
    static String stableCacheKey(String sourcePath, String languageId, NekoModuleMode mode,
                                 String code, String sourceMap) {
        String normalizedPath = sourcePath == null ? "" : sourcePath.replace('\\', '/');
        String normalizedMap = sourceMap == null ? "" : sourceMap;
        String material = "nekojs-prepared/v2\0" + normalizedPath + "\0" + languageId + "\0" + mode.name()
                + "\0" + code + "\0" + normalizedMap;
        return NekoModuleHash.sha256(material);
    }

    public static NekoPreparedModule commonJs(String code, String sourceMap) {
        return commonJs(code, sourceMap, CjsModuleRecord.EMPTY);
    }

    /**
     * A CommonJS module with its static analysis result: dependencies and export shape,
     * see {@link CjsStaticAnalyzer}.
     */
    public static NekoPreparedModule commonJs(String code, String sourceMap, CjsModuleRecord cjsRecord) {
        return new NekoPreparedModule("unknown", null, code, sourceMap, NekoModuleMode.COMMONJS, null, cjsRecord, 0, null);
    }

    /**
     * CommonJS module with an explicit language and source, as the pipeline produces. The three-arg
     * factory defaults to language=unknown and a null source.
     */
    static NekoPreparedModule commonJs(String languageId, String sourcePath, String code,
                                       String sourceMap, CjsModuleRecord cjsRecord) {
        return new NekoPreparedModule(languageId, sourcePath, code, sourceMap, NekoModuleMode.COMMONJS, null, cjsRecord, 0, null);
    }

    public static NekoPreparedModule esm(String code, String sourceMap, NekoEsmModuleAst ast) {
        return new NekoPreparedModule("unknown", null, code, sourceMap, NekoModuleMode.ESM, ast, null, 0, null);
    }

    /** ESM module with an explicit language and source, as the pipeline produces. */
    static NekoPreparedModule esm(String languageId, String sourcePath, String code,
                                  String sourceMap, NekoEsmModuleAst ast) {
        return new NekoPreparedModule(languageId, sourcePath, code, sourceMap, NekoModuleMode.ESM, ast, null, 0, null);
    }
}
