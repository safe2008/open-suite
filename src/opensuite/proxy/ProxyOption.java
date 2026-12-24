package opensuite.proxy;

import opensuite.core.Settings;

import java.util.function.BiConsumer;

/**
 * The Proxy settings that are on or off: where each is kept, what it is until the user sets it, and what it changes.
 * The settings page of the desktop and the Web App, which has no such page, both apply them from here.
 */
public enum ProxyOption {
    INTERCEPT_REQUESTS("interceptRequests", true, (p, on) -> p.interceptRequests = on),
    FIX_NEWLINES("fixNewlines", false, (p, on) -> p.fixRequestNewlines = on),
    CL_REQUESTS("clRequests", true, (p, on) -> p.updateContentLengthRequests = on),
    INTERCEPT_RESPONSES("interceptResponses", false, (p, on) -> p.interceptResponses = on),
    CL_RESPONSES("clResponses", true, (p, on) -> p.updateContentLengthResponses = on),
    WS_CLIENT_TO_SERVER("wsClientToServer", true, (p, on) -> WebSocketConnection.interceptClientToServer = on),
    WS_SERVER_TO_CLIENT("wsServerToClient", true, (p, on) -> WebSocketConnection.interceptServerToClient = on),
    WS_IN_SCOPE_ONLY("wsInScopeOnly", false, (p, on) -> WebSocketConnection.interceptInScopeOnly = on),
    HIGHLIGHT_UNHIDDEN("highlightUnhidden", false, (p, on) -> p.highlightUnhidden = on),
    UNHIDE("unhide", false, (p, on) -> p.unhideHiddenFields = on),
    STRIP_SECURITY_HEADERS("stripSecurityHeaders", false, (p, on) -> p.stripSecurityHeaders = on),
    ENABLE_DISABLED("enableDisabled", false, (p, on) -> p.enableDisabledFields = on),
    REMOVE_LIMITS("removeLimits", false, (p, on) -> p.removeLengthLimits = on),
    REMOVE_JS_VALIDATION("removeJsValidation", false, (p, on) -> p.removeJsValidation = on),
    REMOVE_ALL_JS("removeAllJs", false, (p, on) -> p.removeAllJavaScript = on),
    REMOVE_OBJECTS("removeObjects", false, (p, on) -> p.removeObjectTags = on),
    HTTPS_TO_HTTP("httpsToHttp", false, (p, on) -> p.httpsLinksToHttp = on),
    REMOVE_SECURE("removeSecure", false, (p, on) -> p.removeSecureFlag = on),
    HTTP10("http10", false, (p, on) -> p.http10 = on),
    HTTP10_RESPONSES("http10Responses", false, (p, on) -> p.http10Responses = on),
    CLOSE_RESPONSES("closeResponses", false, (p, on) -> p.closeResponses = on),
    CLOSE_REQUESTS("closeRequests", false, (p, on) -> p.closeRequests = on),
    STRIP_PROXY_HEADERS("stripProxyHeaders", true, (p, on) -> p.stripProxyHeaders = on),
    REMOVE_ENCODINGS("removeEncodings", true, (p, on) -> p.removeUnsupportedEncodings = on),
    STRIP_WS_EXTENSIONS("stripWsExtensions", true, (p, on) -> p.stripWsExtensions = on),
    UNPACK_REQUESTS("unpackRequests", false, (p, on) -> p.unpackRequests = on),
    DISABLE_WEB_INTERFACE("disableWebInterface", false, (p, on) -> p.disableWebInterface = on),
    SUPPRESS_ERRORS("suppressErrors", false, (p, on) -> p.suppressErrors = on),
    DONT_LOG("dontLog", false, (p, on) -> p.dontLog = on);

    /** Where it is kept in the settings. */
    public final String key;
    public final boolean initially;
    private final BiConsumer<ProxyServer, Boolean> effect;

    ProxyOption(String name, boolean initially, BiConsumer<ProxyServer, Boolean> effect) {
        this.key = "proxy.opt." + name;
        this.initially = initially;
        this.effect = effect;
    }

    public boolean isOn(Settings s) { return s.getBool(key, initially); }

    /** Make the proxy do as this option says, without keeping it. */
    public void apply(ProxyServer proxy, boolean on) { effect.accept(proxy, on); }

    /** Make the proxy do as the settings say in all of them. */
    public static void applyAll(Settings s, ProxyServer proxy) {
        for (ProxyOption o : values()) o.apply(proxy, o.isOn(s));
    }
}
