(() => {
  const section = document.querySelector("#updates")
  const build = section.querySelector("#build")
  const result = section.querySelector("#result")
  const message = section.querySelector("#update-status")
  const check = section.querySelector("#check")
  const install = section.querySelector("#install")
  const signin = section.querySelector("#signin")
  const logs = "On the VPS, run journalctl -u byosreal-update.service"
  let deadline = 0

  function wait() {
    deadline ||= Date.now() + 10 * 60 * 1000
    if (Date.now() < deadline) {
      setTimeout(() => refresh(), 3000)
    } else {
      message.textContent = "Timed out waiting for the server. " + logs
      check.disabled = false
      deadline = 0
    }
  }

  async function refresh(action, target) {
    check.disabled = true
    install.hidden = true
    if (action) message.textContent = action === "check" ? "Checking…" : "Requesting update…"
    try {
      const options = {signal: AbortSignal.timeout(55000)}
      if (action) {
        options.method = "POST"
        options.body = new URLSearchParams({action, build: target || ""})
      }
      const response = await fetch("/admin/update", options)
      if (response.status === 401) {
        message.textContent = "The server is responding. Your administration session ended."
        signin.hidden = false
        check.hidden = true
        result.hidden = true
        build.hidden = true
        return
      }
      if (!response.ok) throw new Error()
      const state = await response.json()
      if (state.running || state.busy) {
        message.textContent = state.running ? state.result : "A command-line update is running."
        result.hidden = true
        return wait()
      }
      deadline = 0
      build.textContent = "Installed build " + state.installed +
        (state.checked ? " · Last successful check " + new Date(state.checked).toLocaleString() : "")
      result.hidden = !state.result
      result.textContent = (state.result || "") + (state.backup ? " Backup: " + state.backup : "")
      const available = state.latest > state.installed
      message.textContent = state.rejected ? "Build changed. Review the current offer." :
        state.unavailable ? "Registry unavailable. Retry the check." :
        available ? "A newer build is available." : "No newer build available."
      if (available) {
        install.textContent = "Update server to build " + state.latest
        install.hidden = false
        install.onclick = () => {
          if (confirm("Update from build " + state.installed + " to build " + state.latest +
              "? Service will be briefly interrupted and you will need to sign in again.")) {
            refresh("install", state.latest)
          }
        }
      }
    } catch {
      if (deadline || action === "install") {
        message.textContent = "Waiting for the server to return…"
        return wait()
      }
      message.textContent = "Update service unavailable. " + logs
    }
    check.disabled = false
  }

  check.onclick = () => refresh("check")
  refresh()
})()
