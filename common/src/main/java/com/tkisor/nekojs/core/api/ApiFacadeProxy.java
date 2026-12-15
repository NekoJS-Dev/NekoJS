package com.tkisor.nekojs.core.api;

import com.tkisor.nekojs.api.error.ApiErrorCodes;
import com.tkisor.nekojs.api.error.ApiInvocationException;
import com.tkisor.nekojs.api.surface.ApiSignature;
import com.tkisor.nekojs.api.surface.ApiSymbol;
import com.tkisor.nekojs.api.surface.ApiSymbolId;
import com.tkisor.nekojs.api.surface.ApiRuntimeView;
import graal.graalvm.polyglot.Value;
import graal.graalvm.polyglot.proxy.ProxyExecutable;
import graal.graalvm.polyglot.proxy.ProxyIterable;
import graal.graalvm.polyglot.proxy.ProxyIterator;
import graal.graalvm.polyglot.proxy.ProxyObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

public final class ApiFacadeProxy implements ProxyObject, ProxyIterable {

    private final ApiRuntimeView runtimeView;
    private final ApiSymbolId typeId;
    private final Object implementation;
    private final Set<String> memberNames;
    private final Map<String, ApiSymbol> memberSymbols;
    private final ApiValueMarshaller marshaller;
    private final ApiGuestErrorFactory guestErrorFactory;

    /// Member executables can be reused because they capture no per-call state.
    private final Map<String, ProxyExecutable> memberExecutables = new ConcurrentHashMap<>();

    private ApiFacadeProxy(
            ApiRuntimeView runtimeView,
            ApiSymbolId typeId,
            Object implementation,
            Set<String> memberNames,
            Map<String, ApiSymbol> memberSymbols,
            ApiValueMarshaller marshaller,
            ApiGuestErrorFactory guestErrorFactory) {
        this.runtimeView = Objects.requireNonNull(runtimeView, "runtimeView");
        this.typeId = Objects.requireNonNull(typeId, "typeId");
        this.implementation = implementation;
        this.memberNames = Set.copyOf(memberNames);
        this.memberSymbols = Map.copyOf(memberSymbols);
        this.marshaller = Objects.requireNonNull(marshaller, "marshaller");
        this.guestErrorFactory = guestErrorFactory;
    }

    public static ApiFacadeProxy global(ApiRuntimeView runtimeView, ApiSymbolId typeId, Object implementation) {
        return of(runtimeView, typeId, implementation, null);
    }

    public static ApiFacadeProxy global(
            ApiRuntimeView runtimeView,
            ApiSymbolId typeId,
            Object implementation,
            ApiGuestErrorFactory guestErrorFactory) {
        return of(runtimeView, typeId, implementation, Objects.requireNonNull(guestErrorFactory, "guestErrorFactory"));
    }

    public static ApiFacadeProxy value(ApiRuntimeView runtimeView, ApiSymbolId typeId, Object implementation) {
        return of(runtimeView, typeId, implementation, null);
    }

    private static ApiFacadeProxy of(
            ApiRuntimeView runtimeView,
            ApiSymbolId typeId,
            Object implementation,
            ApiGuestErrorFactory guestErrorFactory) {
        Objects.requireNonNull(runtimeView, "runtimeView");
        Objects.requireNonNull(typeId, "typeId");

        MemberLayout layout = layoutOf(runtimeView, typeId);
        Set<String> memberNames = layout.memberNames();
        Map<String, ApiSymbol> memberSymbols = layout.memberSymbols();

        ApiValueMarshaller marshaller = new ApiValueMarshaller(runtimeView, guestErrorFactory);

        return new ApiFacadeProxy(
                runtimeView, typeId, implementation, memberNames, memberSymbols, marshaller,
                guestErrorFactory);
    }

    /// Member layouts are scoped to a runtime view and type ID.
    /// Weak keys let unused views be collected.
    private static final Map<ApiRuntimeView, ConcurrentHashMap<ApiSymbolId, MemberLayout>> LAYOUT_BY_VIEW =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record MemberLayout(Set<String> memberNames, Map<String, ApiSymbol> memberSymbols) {}

    private static MemberLayout layoutOf(ApiRuntimeView runtimeView, ApiSymbolId typeId) {
        ConcurrentHashMap<ApiSymbolId, MemberLayout> forView =
                LAYOUT_BY_VIEW.computeIfAbsent(runtimeView, rv -> new ConcurrentHashMap<>());
        return forView.computeIfAbsent(typeId, id -> {
            Set<String> names = runtimeView.memberNames(id);
            Map<String, ApiSymbol> symbols = names.stream()
                    .map(name -> {
                        ApiSymbolId memberId = new ApiSymbolId("member", id.qualifiedName() + "." + name);
                        return runtimeView.findSymbol(memberId).map(s -> Map.entry(name, s));
                    })
                    .filter(Optional::isPresent)
                    .map(Optional::get)
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            return new MemberLayout(Set.copyOf(names), Map.copyOf(symbols));
        });
    }

    ApiSymbolId typeId() {
        return typeId;
    }

    Object implementation() {
        return implementation;
    }

    @Override
    public Object getMemberKeys() {
        return memberNames.toArray();
    }

    @Override
    public boolean hasMember(String key) {
        Objects.requireNonNull(key, "key");
        return memberNames.contains(key);
    }

    @Override
    public Object getMember(String key) {
        Objects.requireNonNull(key, "key");

        if (!memberNames.contains(key)) {
            return null;
        }

        ApiSymbol symbol = memberSymbols.get(key);
        if (symbol == null) {
            return null;
        }

        return memberExecutables.computeIfAbsent(key, memberKey -> (ProxyExecutable) arguments -> {
            List<Object> rawArgs = new ArrayList<>();
            for (Value arg : arguments) {
                rawArgs.add(arg);
            }

            try {
                ApiSignature signature = marshaller.selectSignature(symbol, rawArgs);
                String signatureKey = signature.callKey();
                String memberId = symbol.id().value();
                List<Object> marshalledArgs = marshaller.marshalArguments(signature, rawArgs, memberId);
                Object rawReturn = runtimeView.invoke(symbol.id(), signatureKey, implementation, marshalledArgs);
                return marshaller.marshalReturn(rawReturn, signature.returnType(), false, memberId);
            } catch (ApiInvocationException e) {
                ApiRuntimeException normalized = normalize(e, symbol.id());
                if (guestErrorFactory != null) {
                    return guestErrorFactory.raise(normalized);
                }
                throw normalized;
            } catch (Exception e) {
                ApiRuntimeException normalized = new ApiRuntimeException(
                        ApiErrorCodes.INVOCATION_ERROR,
                        "Failed to invoke " + symbol.id(),
                        symbol.id().value(), platform(), minecraftVersion(), null, null, e);
                if (guestErrorFactory != null) {
                    return guestErrorFactory.raise(normalized);
                }
                throw normalized;
            }
        });
    }

    static ApiFacadeProxy value(
            ApiRuntimeView runtimeView,
            ApiSymbolId typeId,
            Object implementation,
            ApiGuestErrorFactory guestErrorFactory) {
        return of(runtimeView, typeId, implementation, guestErrorFactory);
    }

    private ApiRuntimeException normalize(ApiInvocationException error, ApiSymbolId memberId) {
        Map<String, String> details = new LinkedHashMap<>(error.details());
        String requiredCapability = details.remove("requiredCapability");
        String replacement = details.remove("replacement");
        details.remove("symbolId");
        details.remove("platform");
        details.remove("minecraftVersion");
        return new ApiRuntimeException(
                error.code(),
                error.getMessage(),
                memberId.value(),
                platform(),
                minecraftVersion(),
                requiredCapability,
                replacement,
                details,
                error);
    }

    private String platform() {
        return runtimeView.environmentSnapshot() == null
                ? null
                : runtimeView.environmentSnapshot().environmentKey().loaderId();
    }

    private String minecraftVersion() {
        return runtimeView.environmentSnapshot() == null
                ? null
                : runtimeView.environmentSnapshot().environmentKey().minecraftVersion();
    }

    @Override
    public void putMember(String key, Value value) {
        throw new UnsupportedOperationException("Managed API values are read-only");
    }

    /**
     * Makes the proxy visible to a script's {@code for...of} when the implementation under it is
     * itself iterable, for example the entry id list of {@code RegistryView}. Elements pass through
     * unchanged; the only iterable implementation today yields String ids.
     */
    @Override
    public ProxyIterator getIterator() {
        if (!(implementation instanceof Iterable<?> iterable)) {
            return null;
        }
        Iterator<?> iterator = iterable.iterator();
        return new ProxyIterator() {
            @Override
            public boolean hasNext() {
                return iterator.hasNext();
            }

            @Override
            public Object getNext() {
                return iterator.next();
            }
        };
    }

    @Override
    public boolean removeMember(String key) {
        return false;
    }
}
