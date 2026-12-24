-- Puente entre Streamio Cast y mpv.
--
-- La app escribe la "sesión" (subtítulos bajados, ajustes de NVIDIA, fluidez) en un JSON y pasa su
-- ruta en la variable STREAMIO_SESSION. Este script:
--   * carga los subtítulos de internet con su nombre e idioma, y elige el correcto;
--   * activa RTX Video Super Resolution / RTX Video HDR con el filtro d3d11vpp de mpv;
--   * escribe cada segundo el estado (posición, pausa, fin, pistas elegidas) en un archivo que la
--     app lee para guardar dónde vas, sincronizar con Stremio y pasar al siguiente episodio;
--   * lee las órdenes de la app (cargar el siguiente episodio, mostrar un aviso, cerrar).

local mp = require 'mp'
local utils = require 'mp.utils'
local msg = require 'mp.msg'

local session_path = os.getenv("STREAMIO_SESSION")
if not session_path or session_path == "" then
    return -- mpv abierto a mano: el script no hace nada
end

local session = {}
local status = { pos = 0, duration = 0, paused = false, ended = false, want_next = false, notes = {} }
local last_command = 0
-- Mientras carga un vídeo, mpv todavía da la posición del anterior: no se le cuenta a la app.
local loading = true
local subs_added_for = nil

-- --- Utilidades ----------------------------------------------------------------------

local function read_file(path)
    local f = io.open(path, "rb")
    if not f then return nil end
    local text = f:read("*a")
    f:close()
    return text
end

local function write_atomic(path, text)
    local tmp = path .. ".tmp"
    local f = io.open(tmp, "wb")
    if not f then return end
    f:write(text)
    f:close()
    -- En Windows rename no reemplaza: primero se borra el anterior.
    os.remove(path)
    os.rename(tmp, path)
end

local function load_session(path)
    local text = read_file(path)
    if not text then
        msg.error("No pude leer la sesión " .. tostring(path))
        return {}
    end
    local data = utils.parse_json(text)
    return data or {}
end

local function note(key, text)
    status.notes[key] = text
end

-- Códigos de idioma de 2 y 3 letras que usan los archivos ("spa", "eng", "es"…).
local LANG = {
    es = { es = true, spa = true, esp = true, ["es-la"] = true, ["es-es"] = true, ["es-419"] = true },
    en = { en = true, eng = true },
    pt = { pt = true, por = true, pob = true, ["pt-br"] = true },
    fr = { fr = true, fre = true, fra = true },
    it = { it = true, ita = true },
    de = { de = true, ger = true, deu = true },
    ja = { ja = true, jpn = true },
    ko = { ko = true, kor = true },
}

local function same_lang(code, wanted)
    if not code or not wanted then return false end
    code = string.lower(code)
    wanted = string.lower(wanted)
    if code == wanted then return true end
    local family = LANG[wanted]
    return family ~= nil and family[code] == true
end

-- --- Subtítulos -----------------------------------------------------------------------

local function add_subtitles()
    local path = mp.get_property("path")
    if subs_added_for == path then return end
    subs_added_for = path
    local subs = session.subs or {}
    local selected = false
    for _, s in ipairs(subs) do
        local flag = "auto"
        if s.select and not selected then
            flag = "select"
            selected = true
        end
        mp.commandv("sub-add", s.file, flag, s.title or "", s.lang or "")
    end
    -- Uno del archivo elegido antes (por idioma).
    if not selected and session.embeddedSubLang then
        for _, t in ipairs(mp.get_property_native("track-list") or {}) do
            if t.type == "sub" and not t.external and same_lang(t.lang, session.embeddedSubLang) then
                mp.set_property_number("sid", t.id)
                selected = true
                break
            end
        end
    end
    if session.subsOff then
        mp.set_property("sid", "no")
    end
end

-- Como Stremio: si el audio ya está en tu idioma, los subtítulos sobran (salvo que los hayas elegido).
local function maybe_hide_subs_for_audio()
    local wanted = session.autoSubsUnlessAudio
    if not wanted then return end
    local audio = mp.get_property_native("current-tracks/audio")
    if audio and same_lang(audio.lang, wanted) then
        local sub = mp.get_property_native("current-tracks/sub")
        -- Se dejan los "forzados" (partes habladas en otro idioma).
        if sub and not sub.forced then
            mp.set_property("sid", "no")
            note("subs", "Audio en tu idioma: subtítulos apagados (puedes activarlos en el menú).")
        end
    end
end

-- --- NVIDIA: Super Resolution y Video HDR -----------------------------------------------

-- ¿El vídeo ya es HDR o Dolby Vision? Dolby Vision perfil 5 llega marcado como "bt.709" (los colores
-- los reconstruye mpv con sus metadatos), así que se mira también la pista y el nombre del archivo.
local function is_hdr_source(vp)
    if session.sourceHdr then return true end
    if not vp then return false end
    if vp.gamma == "pq" or vp.gamma == "hlg" or vp.primaries == "bt.2020" then return true end
    local v = mp.get_property_native("current-tracks/video")
    if v and (v["dolby-vision-profile"] or v["dolby-vision-level"]) then return true end
    return false
end

-- 10 bits sin marcas de HDR en 4K casi siempre es HDR mal etiquetado: mejor no tocarlo.
local function is_ten_bit(vp)
    local fmt = vp["hw-pixelformat"] or vp.pixelformat or ""
    return fmt:find("p010") ~= nil or fmt:find("10") ~= nil
end

local announced_for = nil

-- Aviso en la pantalla del reproductor: qué está haciendo la tarjeta con este vídeo.
local function announce(text)
    local path = mp.get_property("path")
    if announced_for == path then return end
    announced_for = path
    mp.add_timeout(1.5, function() mp.osd_message(text, 5) end)
end

local function apply_nvidia()
    mp.command("no-osd vf remove @rtx")
    mp.command("no-osd vf remove @rtxup")
    local vp = mp.get_property_native("video-params")
    if not vp or not vp.w or vp.w == 0 then return end

    -- Con la fluidez IA los cuadros salen de RIFE en la memoria del PC: para escalarlos con NVIDIA
    -- hay que volver a subirlos a la tarjeta (hwupload) antes del filtro d3d11vpp.
    local ai = session.smooth == "AI"
    if ai and not session.aiVsr then
        note("vsr", "Fluidez IA sin Super Resolution (actívala en Ajustes → IA + Super Resolution).")
        return
    end

    local hdr_source = is_hdr_source(vp)
    local suspicious = is_ten_bit(vp) and vp.w > 2600
    local want_hdr = session.hdrDisplay and session.rtxHdr and not hdr_source and not suspicious

    local scale = 1
    if session.vsr and not hdr_source and not suspicious then
        local dw = mp.get_property_number("display-width") or mp.get_property_number("osd-width") or 0
        local dh = mp.get_property_number("display-height") or mp.get_property_number("osd-height") or 0
        if dw > 0 and dh > 0 then
            local s = math.min(dw / vp.w, dh / vp.h)
            if s >= 1.1 then scale = math.floor(s * 10 + 0.5) / 10 end
        end
    end

    if scale <= 1 and not want_hdr then
        if hdr_source or suspicious then
            note("vsr", "Vídeo HDR / Dolby Vision: se muestra con su HDR propio (RTX no hace falta).")
            announce("HDR / Dolby Vision del vídeo")
        elseif session.vsr and vp.h >= (mp.get_property_number("display-height") or 1440) then
            note("vsr", "El vídeo ya tiene la resolución de tu pantalla o más: Super Resolution no hace falta.")
        else
            note("vsr", "El vídeo ya tiene la resolución de tu pantalla: no hace falta escalar.")
        end
        return
    end

    local spec = "@rtx:d3d11vpp="
    local parts = {}
    if scale > 1 then
        table.insert(parts, "scale=" .. string.format("%.1f", scale))
        table.insert(parts, "scaling-mode=nvidia")
    end
    if want_hdr then
        -- Sin "format": con RTX Video HDR mpv elige solo el de 10 bits; forzar nv12 daña los colores.
        table.insert(parts, "nvidia-true-hdr")
    elseif vp.pixelformat and vp.pixelformat ~= "nv12" then
        -- Super Resolution no acepta 10 bits en SDR: se pasa a 8 bits.
        table.insert(parts, "format=nv12")
    end
    spec = spec .. table.concat(parts, ":")

    if ai then
        local _, uperr = mp.command_native({ "vf", "append", "@rtxup:hwupload" })
        if uperr then
            note("vsr", "No se pudo subir los cuadros de la IA a la tarjeta (" .. tostring(uperr) .. "): queda solo la IA.")
            return
        end
    end
    local ok, err = mp.command_native({ "vf", "append", spec })
    if ok == nil and err then
        mp.command("no-osd vf remove @rtxup")
        if ai then
            note("vsr", "Super Resolution no funcionó junto con la IA (" .. tostring(err) .. "): queda solo la IA.")
        else
            note("vsr", "mpv no aceptó el filtro de NVIDIA (" .. tostring(err) .. "). Revisa que el driver esté al día.")
        end
    else
        local what = {}
        if scale > 1 then table.insert(what, string.format("Super Resolution x%.1f", scale)) end
        if want_hdr then table.insert(what, "Video HDR") end
        if ai then table.insert(what, "fluidez IA") end
        note("vsr", "RTX activo: " .. table.concat(what, " + "))
        announce("RTX: " .. table.concat(what, " + "))
    end
end

-- --- Estado para la app -----------------------------------------------------------------

local function write_status()
    if not session.statusFile then return end
    status.session = session.id
    status.loading = loading
    if loading then
        status.pos = 0
        status.duration = 0
    else
        status.pos = mp.get_property_number("time-pos") or status.pos
        status.duration = mp.get_property_number("duration") or status.duration
    end
    status.paused = mp.get_property_bool("pause") or false
    status.path = mp.get_property("path")

    local sub = mp.get_property_native("current-tracks/sub")
    if sub then
        status.sub = { lang = sub.lang, title = sub.title, external = sub.external, file = sub["external-filename"] }
    else
        status.sub = { off = true }
    end
    local audio = mp.get_property_native("current-tracks/audio")
    status.audio_lang = audio and audio.lang or nil
    status.cache_sec = mp.get_property_number("demuxer-cache-duration") or 0
    write_atomic(session.statusFile, utils.format_json(status))
end

-- --- Órdenes de la app -------------------------------------------------------------------

local function run_command(cmd)
    if cmd.action == "osd" then
        mp.osd_message(cmd.text or "", cmd.seconds or 4)
    elseif cmd.action == "load" then
        -- Siguiente episodio: nueva sesión (sus subtítulos) y nuevo vídeo en la misma ventana.
        if cmd.session then
            session = load_session(cmd.session)
            session_path = cmd.session
        end
        status.ended = false
        status.want_next = false
        status.notes = {}
        loading = true
        subs_added_for = nil
        mp.set_property("force-media-title", session.title or "")
        -- Inicio solo para este archivo (el --start con el que se abrió mpv era del primero).
        local start = "0"
        if cmd.start and cmd.start > 0 then start = string.format("%.1f", cmd.start) end
        -- Al terminar un vídeo mpv queda en pausa (keep-open) y el siguiente la heredaba.
        mp.set_property_bool("pause", false)
        mp.commandv("loadfile", cmd.url, "replace", "-1", "start=" .. start)
    elseif cmd.action == "subs" then
        -- Subtítulos que terminaron de bajar con el vídeo ya abierto.
        if cmd.session then session.subs = load_session(cmd.session).subs end
        if not loading then
            subs_added_for = nil
            add_subtitles()
            mp.add_timeout(0.3, maybe_hide_subs_for_audio)
        end
    elseif cmd.action == "quit" then
        mp.command("quit")
    end
end

-- La app deja las últimas órdenes juntas, para que no se pierda ninguna si llegan muy seguidas.
local function check_commands()
    if not session.commandFile then return end
    local text = read_file(session.commandFile)
    if not text then return end
    local data = utils.parse_json(text)
    if not data or not data.commands then return end
    for _, cmd in ipairs(data.commands) do
        if cmd.seq and cmd.seq > last_command then
            last_command = cmd.seq
            run_command(cmd)
        end
    end
end

-- --- Eventos ----------------------------------------------------------------------------

session = load_session(session_path)

-- Si la fluidez IA no arranca (VapourSynth o RIFE fallan), mpv se queda sin imagen y solo suena.
-- En ese caso se quita el filtro, se vuelve a la decodificación normal y se recupera el vídeo.
local function rescue_video_if_ai_failed()
    if session.smooth ~= "AI" then return end
    if mp.get_property_native("current-tracks/video") then return end
    local has_video = false
    for _, t in ipairs(mp.get_property_native("track-list") or {}) do
        if t.type == "video" and not t.albumart then has_video = true break end
    end
    if not has_video then return end
    msg.warn("La fluidez IA falló: se reproduce sin ella")
    mp.command("no-osd vf remove @rife")
    session.smooth = "OFF"
    mp.set_property("hwdec", "d3d11va")
    mp.set_property("vid", "auto")
    note("ai", "La fluidez IA no arrancó (revisa el registro): se reproduce sin ella.")
    mp.osd_message("La fluidez IA no arrancó: se reproduce sin ella", 5)
end

-- Botón "Siguiente episodio" en la barra de uosc (button:streamio-next en uosc.conf).
local function update_next_button()
    mp.commandv("script-message-to", "uosc", "set-button", "streamio-next", (utils.format_json({
        icon = "skip_next",
        tooltip = "Siguiente episodio (N)",
        command = "script-binding streamio/streamio-next",
        hide = not session.series,
    })))
end

mp.register_event("file-loaded", function()
    loading = false
    update_next_button()
    rescue_video_if_ai_failed()
    add_subtitles()
    -- Las pistas elegidas por mpv ya están: se decide si sobran los subtítulos.
    mp.add_timeout(0.3, maybe_hide_subs_for_audio)
    write_status()
end)

-- El búfer largo es solo para arrancar: si luego se queda sin datos, se reanuda con 5 s.
local restarted_for = nil
mp.register_event("playback-restart", function()
    local path = mp.get_property("path")
    if restarted_for == path then return end
    restarted_for = path
    mp.add_timeout(2, function() mp.set_property_number("cache-pause-wait", 5) end)
end)

mp.observe_property("video-params", "native", function()
    apply_nvidia()
end)

mp.observe_property("fullscreen", "bool", function()
    -- Al pasar a pantalla completa cambia cuánto hay que escalar.
    mp.add_timeout(0.5, apply_nvidia)
end)

mp.observe_property("eof-reached", "bool", function(_, eof)
    if eof then
        status.ended = true
        write_status()
    end
end)

-- Siguiente episodio: tecla N, menú del clic derecho y botón de la barra (solo en series).
local want_next_timer = nil
mp.add_key_binding("n", "streamio-next", function()
    if not session.series then
        mp.osd_message("Esto no es una serie: no hay siguiente episodio", 3)
        return
    end
    status.want_next = true
    mp.osd_message("Siguiente episodio…", 2)
    write_status()
    -- Si la app no lo carga (por ejemplo, era el último), el pedido se olvida para no repetirse solo.
    if want_next_timer then want_next_timer:kill() end
    want_next_timer = mp.add_timeout(6, function() status.want_next = false end)
end)

-- ¿La tarjeta no alcanza? Si se saltan muchos cuadros seguidos, se avisa con qué ajuste bajar.
local last_drops = nil
local slow_rounds = 0
mp.add_periodic_timer(10, function()
    local drops = (mp.get_property_number("frame-drop-count") or 0) + (mp.get_property_number("decoder-frame-drop-count") or 0)
    local before = last_drops
    last_drops = drops
    if loading or not before or drops < before or mp.get_property_bool("pause") or mp.get_property_bool("paused-for-cache") then
        slow_rounds = 0
        return
    end
    local fps = mp.get_property_number("estimated-vf-fps") or 24
    if drops - before > fps then slow_rounds = slow_rounds + 1 else slow_rounds = 0 end
    if slow_rounds == 2 and not status.notes.slow then
        local tip = "Prueba con Super Resolution más baja o apagada."
        if session.smooth == "AI" then tip = "Prueba el modelo liviano o apaga IA + Super Resolution en Ajustes." end
        note("slow", "La tarjeta no alcanza a procesar este vídeo. " .. tip)
        mp.osd_message("La tarjeta no alcanza a procesar este vídeo.\n" .. tip, 6)
    end
end)

mp.register_event("shutdown", function()
    status.quit = true
    write_status()
end)

mp.add_periodic_timer(1, write_status)
mp.add_periodic_timer(0.5, check_commands)

if session.title then
    mp.set_property("force-media-title", session.title)
end

-- uosc puede cargar después de este script: el botón se manda también al poco de abrir.
mp.add_timeout(0.5, update_next_button)
