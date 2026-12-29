const picker = document.querySelector("#emoji-picker")
const search = picker.querySelector("input")
const summary = picker.querySelector("[role=status]")
const results = picker.querySelector("#emoji-results")
const previous = picker.querySelector("#previous")
const next = picker.querySelector("#next")
const pageSize = 48
let catalog
let slot
let offset

function showPage(start) {
  offset = start
  const words = search.value.toLowerCase().trim().split(/\s+/)
  const matches = catalog.filter(([emoji, name]) =>
    words.every(word => emoji.includes(word) || name.toLowerCase().includes(word)))
  const page = matches.slice(start, start + pageSize)
  summary.textContent = page.length ? `${start + 1}–${start + page.length} of ${matches.length}` : "No matching emojis"
  previous.disabled = !start
  next.disabled = start + pageSize >= matches.length
  results.replaceChildren()
  for (const [emoji, name] of page) {
    const button = document.createElement("button")
    button.type = "button"
    button.className = "emoji"
    button.title = name
    button.setAttribute("aria-label", name)
    button.textContent = emoji
    button.onclick = () => {
      slot.textContent = emoji
      slot.nextElementSibling.value = emoji
      picker.close()
    }
    results.append(button)
  }
  results.scrollTop = 0
}

async function openPicker(button) {
  slot = button
  search.value = ""
  picker.showModal()
  if (!catalog) {
    summary.textContent = "Loading emojis…"
    next.disabled = previous.disabled = true
    try {
      const response = await fetch("/admin/emojis")
      if (!response.ok) throw new Error()
      catalog = Object.entries(await response.json()).map(([emoji, name]) => [emoji, name.replace(/^E[\d.]+ /, "")])
    } catch {
      summary.textContent = "Could not load emojis. Check your connection and sign in again if needed."
      return
    }
  }
  showPage(0)
}

document.querySelectorAll(".slots button").forEach((button, index) => {
  button.setAttribute("aria-label", `Choose emoji for slot ${index + 1}`)
  button.onclick = () => openPicker(button)
})
search.oninput = () => { if (catalog) showPage(0) }
search.onkeydown = event => {
  if (event.key === "ArrowDown" || event.key === "Enter") {
    event.preventDefault()
    results.firstElementChild?.focus()
  }
}
previous.onclick = () => showPage(offset - pageSize)
next.onclick = () => showPage(offset + pageSize)
