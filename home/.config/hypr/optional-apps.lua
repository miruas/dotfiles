-- Keep the bindings local to the applications that provide them.
local function installed(file)
    local handle = io.open(file, "r")
    if not handle then return false end
    handle:close()
    return true
end

local bin = os.getenv("HOME") .. "/.local/bin/"
if installed(bin .. "layer") then
    hl.window_rule({name = "layer-controls", match = {class = "^katman$"}, float = true})
    hl.window_rule({
        name = "layer-editor", match = {class = "^io[.]github[.]miruas[.]Layer$"},
        float = true, center = true, size = {"monitor_w*0.76", "monitor_h*0.82"},
    })
    hl.bind("SUPER + ALT + Z", hl.dsp.exec_cmd(bin .. "layer ui"),
        {description = "Layer editor", allow_input_capture = true})
end
if installed("/usr/bin/omniclicker") then
    hl.bind("F8", hl.dsp.exec_cmd("/usr/bin/omniclicker --toggle-id F8"),
        {allow_input_capture = true})
end
if installed(bin .. "sober-isolated") then
    hl.bind("SUPER + ALT + L", hl.dsp.exec_cmd(bin .. "sober-isolated toggle"),
        {dont_inhibit = true, allow_input_capture = true, submap_universal = true})
end

-- The workspace can be used independently of a Codex autostart entry.
hl.bind("SUPER + SHIFT + C", hl.dsp.workspace.toggle_special("codex"))
