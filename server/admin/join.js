const code = location.hash.slice(1)
document.querySelector("#origin").value = location.origin
document.querySelector("#invitation").value = /^[A-Za-z0-9_-]{1,128}$/.test(code) ? code : "Invalid invitation"
history.replaceState(null, "", "/join")
