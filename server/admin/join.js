function invitationCode() {
  const pattern = /^[A-Za-z0-9_-]{1,128}$/
  const incoming = location.hash.slice(1)
  try {
    if (!incoming) {
      const saved = sessionStorage.getItem("invitation")
      return saved && pattern.test(saved) ? saved : ""
    }
    sessionStorage.removeItem("invitation")
    if (pattern.test(incoming)) sessionStorage.setItem("invitation", incoming)
  } catch {
  }
  return pattern.test(incoming) ? incoming : ""
}

function showInvitation() {
  const code = invitationCode()
  history.replaceState(null, "", "/join")
  document.querySelector("#origin").value = location.origin
  document.querySelector("#invitation").value = code
  document.querySelector("#missing").hidden = !!code
  document.querySelector("#manual").hidden = !code
  const open = document.querySelector("#open")
  open.hidden = !code || location.protocol !== "https:"
  if (open.hidden) open.removeAttribute("href")
  else open.href = `intent://${location.host}/join#${code}#Intent;scheme=https;package=org.byosreal.app;end`
}

showInvitation()
window.addEventListener("hashchange", showInvitation)
