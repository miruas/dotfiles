-- Photo viewers and video players open as movable floating windows.
-- Keep HoYoverse game frames progressing on inactive workspaces.
-- Proton may replace the executable class with steam_app_<shortcut id>.
hl.window_rule({
    name = "hoyoverse-background-title",
    match = { title = "(?i)^(Genshin Impact|Honkai: Star Rail|Honkai: StarRail)$" },
    render_unfocused = true,
})
hl.window_rule({
    name = "hoyoverse-background-executable",
    match = { class = "(?i)^(genshinimpact[.]exe|starrail[.]exe)$" },
    render_unfocused = true,
})

hl.window_rule({
    name = "media-viewers-floating",
    match = { class = "^(org[.]kde[.]gwenview|gwenview|org[.]kde[.]haruna|haruna|mpv|vlc|Vlc|org[.]gnome[.]gThumb|gthumb|org[.]gnome[.]gitlab[.]YaLTeR[.]VideoTrimmer|video-trimmer|aurora-media|io[.]github[.]daniacosta_dev[.]AuroraMediaPlayer)$" },
    float = true,
})

hl.window_rule({ match = { class = "^local[.]dotfiles[.]ThemeManager$" }, float = true })

-- Screenshot editor and standalone theme settings stay movable.
hl.window_rule({
    name = "screenshot-editor-floating",
    match = { class = "^(com[.]gabm[.]satty|satty)$" },
    float = true,
})
