-- The virtual second screen and the main display both show workspaces 1..10.
-- Leave primary unset for automatic selection, or specify an output name here.
local primary = nil
local secondary = "SECOND_SCREEN"
local backup = "SCREEN_ACTIVE_MAIN"
local M = {}

local function destinations()
    local first, preferred, second, virtual
    for _, m in ipairs(hl.get_monitors()) do
        if m.name == secondary then
            second = m
        elseif m.name == backup then
            virtual = m
        elseif m.name == primary then
            preferred = m
        elseif not first then
            first = m
        end
    end
    return virtual or preferred or first, second
end

local function rule(id, target)
    if not target then return end
    local label = id > 100 and id - 100 or id
    hl.workspace_rule({workspace = tostring(id), monitor = target.name,
        default_name = tostring(label), default = id == 101})
end

local function place(ws, target)
    if not target or not ws.monitor then return end
    local current = type(ws.monitor) == "string" and ws.monitor or ws.monitor.name
    if current ~= target.name then
        hl.dispatch(hl.dsp.workspace.move({workspace = ws.id, monitor = target.name}))
    end
end

function M.configure()
    local main, second = destinations()
    for n = 1, 10 do
        rule(n, main)
        rule(100 + n, second)
    end
    for _, ws in ipairs(hl.get_workspaces()) do
        if second and ws.id >= 101 and ws.id <= 110 and ws.name == tostring(ws.id) then
            hl.dispatch(hl.dsp.workspace.rename({workspace = ws.id, name = tostring(ws.id - 100)}))
        end
    end
end

function M.activate(n, move_window)
    local focused = hl.get_active_monitor()
    local main, second = destinations()
    local target = focused and focused.name == secondary and second or main or second
    local id = n + (target and target.name == secondary and 100 or 0)
    rule(id, target)
    for _, ws in ipairs(hl.get_workspaces()) do
        if ws.id == id then place(ws, target) end
    end
    if move_window then
        hl.dispatch(hl.dsp.window.move({workspace = id, follow = false}))
    else
        hl.dispatch(hl.dsp.focus({workspace = id}))
    end
end

function M.reconcile()
    M.configure()
    local main, second = destinations()
    for _, ws in ipairs(hl.get_workspaces()) do
        if ws.id >= 1 and ws.id <= 10 then place(ws, main) end
        if ws.id >= 101 and ws.id <= 110 then place(ws, second) end
    end
end

M.configure()
hl.on("monitor.added", M.configure)
hl.on("monitor.removed", M.configure)
return M
