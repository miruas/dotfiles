-- Run with Lua and a mock compositor. No dispatch reaches a desktop.
local primary = {name = "DP-1"}
local secondary = {name = "SECOND_SCREEN"}
local virtual = {name = "SCREEN_ACTIVE_MAIN"}
local monitors, active, spaces = {primary}, primary, {}
local rules, actions, events = {}, {}, {}

local function dispatcher(kind)
    return function(args)
        args.kind = kind
        return args
    end
end

hl = {
    get_monitors = function() return monitors end,
    get_active_monitor = function() return active end,
    get_workspaces = function() return spaces end,
    workspace_rule = function(row) rules[row.workspace] = row end,
    dispatch = function(a) table.insert(actions, a) end,
    on = function(event, f) events[event] = f end,
    dsp = {
        focus = dispatcher("focus"),
        workspace = {move = dispatcher("place"), rename = dispatcher("rename")},
        window = {move = dispatcher("move")},
    },
}

local ws = dofile("home/.config/hypr/monitor-workspaces.lua")
assert(rules["10"].monitor == primary.name and rules["101"] == nil)
ws.activate(10, false)
assert(actions[1].kind == "focus" and actions[1].workspace == 10)

monitors, active = {primary, secondary}, secondary
spaces = {{id = 101, name = "101", monitor = primary}}
events["monitor.added"]()
assert(rules["101"].monitor == secondary.name and rules["101"].default)
assert(rules["110"].default_name == "10")
assert(actions[2].kind == "rename" and actions[2].name == "1")
ws.activate(1, true)
assert(actions[3].kind == "place" and actions[3].monitor == secondary.name)
assert(actions[4].kind == "move" and actions[4].workspace == 101 and actions[4].follow == false)

monitors, active = {primary, secondary, virtual}, virtual
events["monitor.added"]()
ws.activate(3, false)
assert(rules["3"].monitor == virtual.name and actions[#actions].workspace == 3)
assert(rules["101"].monitor == secondary.name)
monitors, active = {primary}, primary
events["monitor.removed"]()
assert(rules["3"].monitor == primary.name)

monitors, active, spaces = {}, nil, {}
ws.activate(1, false)
assert(actions[#actions].kind == "focus" and actions[#actions].workspace == 1)
