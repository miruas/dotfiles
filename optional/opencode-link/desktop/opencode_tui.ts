// OpenCode Link can only inspect or switch the session of its own Konsole window.
// No listener or hooks in terminals launched outside the integration.
import { Plugin } from "@opencode/plugin/tui"
import { createServer } from "node:net"
import { lstatSync, chmodSync } from "node:fs"

const session = /^ses_[A-Za-z0-9_-]{8,80}$/

export default Plugin.define({
  id: "infra-control.opencode-link",
  setup(context) {
    if (process.env.INFRA_CODE_WINDOW !== "1" || !process.getuid) return
    const dir = process.env.XDG_RUNTIME_DIR + "/infra-code-ui"
    const stat = lstatSync(dir)
    if (!stat.isDirectory() || stat.uid !== process.getuid() || (stat.mode & 0o077) !== 0) return
    const path = dir + "/terminal.sock"
    let switching = false

    function current() {
      const route = context.ui.router.current()
      return route.type === "session" && session.test(route.sessionID) ? route.sessionID : "-"
    }

    const server = createServer(socket => {
      socket.setTimeout(2300, () => socket.destroy())
      socket.on("error", () => socket.destroy())
      let line = ""
      let handled = false
      socket.on("data", async bytes => {
        if (handled) return
        line += bytes.toString("utf8")
        if (line.length > 96) return socket.destroy()
        if (!line.endsWith("\n")) return
        handled = true
        const target = line.slice(0, -1)
        if (target === "?") return socket.end(current() + "\n")
        if (switching || !session.test(target)) return socket.end("-\n")
        switching = true
        try {
          if (current() !== target) {
            await context.data.session.sync(target as never)
            if (!context.data.session.get(target as never) || socket.destroyed) return socket.end("-\n")
            context.ui.router.navigate({ type: "session", sessionID: target as never })
            for (let n = 0; n < 25 && current() !== target; n++) {
              await new Promise(resolve => setTimeout(resolve, 30))
            }
          }
          socket.end(current() + "\n")
        } catch {
          socket.end("-\n")
        } finally {
          switching = false
        }
      })
    })
    server.on("error", () => server.close())
    server.listen(path, () => chmodSync(path, 0o600))
    return () => { server.close() }
  },
})
