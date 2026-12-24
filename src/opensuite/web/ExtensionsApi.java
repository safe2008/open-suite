package opensuite.web;

import opensuite.core.Json;
import opensuite.core.Settings;
import opensuite.extensions.ExtensionLoader;
import opensuite.script.EnabledScripts;
import opensuite.script.ScriptKind;
import opensuite.script.ScriptLibrary;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Collectors;

/** The extensions and scripts the desktop keeps. They are listed and not loaded: extensions are made of its windows. */
final class ExtensionsApi {

    private ExtensionsApi() {}

    static String json(Path home, Settings settings) {
        String extensions = ExtensionLoader.saved(home.resolve("extensions.tsv")).stream()
                .map(x -> "{\"name\":" + Json.quote(x.file().getName()) + ",\"type\":" + Json.quote(x.type()) + ",\"path\":" + Json.quote(x.file().getPath())
                        + ",\"found\":" + x.file().isFile() + ",\"loads\":" + x.autoReload() + "}")
                .collect(Collectors.joining(",", "[", "]"));
        String scripts = Arrays.stream(ScriptKind.values()).map(kind -> scripts(kind, settings)).filter(s -> !s.isEmpty()).collect(Collectors.joining(",", "[", "]"));
        return "{\"extensions\":" + extensions + ",\"scripts\":" + scripts + "}";
    }

    private static String scripts(ScriptKind kind, Settings settings) {
        EnabledScripts enabled = new EnabledScripts(settings, kind);
        // The scans here run the enabled checks. The other kinds have their place in the desktop's windows.
        return new ScriptLibrary(kind.dir(ScriptKind.root())).scripts().entrySet().stream()
                .map(s -> "{\"name\":" + Json.quote(s.getKey()) + ",\"kind\":" + Json.quote(kind.label) + ",\"runs\":" + (kind == ScriptKind.SCAN_CHECK && enabled.isEnabled(s.getKey(), s.getValue()))
                        + ",\"desktopOnly\":" + (kind != ScriptKind.SCAN_CHECK) + ",\"source\":" + Json.quote(s.getValue()) + "}")
                .collect(Collectors.joining(","));
    }
}
