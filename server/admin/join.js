const code = location.hash.slice(1)
const valid = /^[A-Za-z0-9_-]{1,128}$/.test(code)
document.querySelector("#origin").value = location.origin
document.querySelector("#invitation").value = valid ? code : "Invalid invitation"
history.replaceState(null, "", "/join")
if (valid && location.protocol === "https:") {
  const open = document.querySelector("#open")
  open.href = `intent://${location.host}/join#${code}#Intent;scheme=https;package=org.byosreal.app;end`
  open.hidden = false
}
