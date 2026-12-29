# Byos-Real

![Byos-Real — Share in Control](logo-extended.svg)

## What we stand for

Byos-Real gives friends and families a place to share one ordinary moment a day.
The people in each community choose who runs their server and where their photos live.

The first impression should feel like a friend saving you a seat. A small, tilted photo brings playfulness.
The steady hand beneath it conveys care. Carry that balance into every screen.

| Value | How it shows up |
| --- | --- |
| Belonging | Give familiar faces, names and everyday scenes the most space. |
| Friendship | Invite a personal response. Keep comparisons and popularity scores out of the feed. |
| Autonomy | Show the selected server and the audience before someone shares a photo. |
| Data security | Explain who can access stored photos and when the server deletes them. |
| Simplicity | Give each screen one obvious next action and keep secondary choices within reach. |

## Name and voice

Write **Byos-Real** with both capitals and the hyphen. **Byos** is the parent brand. **Real** is the product.
The hand belongs exclusively to Byos-Real. Use **Share in Control** exactly as written, without a final period.
Reserve the claim for introductions, presentations and the extended logo.

Write like a dependable friend. Use short sentences, ordinary verbs and sentence case.
Give people enough information to make a choice. Describe late posts matter-of-factly.

| Moment | Example |
| --- | --- |
| Joining | “You’re joining photos.example.org.” |
| Trust | “The person running this server can access stored photos.” |
| Daily reminder | “What’s happening around you?” |
| Friends-only feed | “Shared with friends on this server.” |
| Server-wide feed | “Shared with everyone on this server.” |
| Missed window | “You can still share today’s moment.” |
| Failed upload | “Upload failed. Check your connection and try again.” |

Use the actual server name, visibility and retention policy. Explain the daily posting requirement separately.
Avoid blanket promises such as “Only you can see your photos” or “Your photos stay forever.”

## Logo system

![Byos-Real](logo-standard.svg)

The open palm curves around a Butter photo tilted 13° counterclockwise. Keep the gap between the two shapes.
The tilt is the playful detail. Keep the lettering level and the photo square.

| Artwork | Composition | Use | Minimum width |
| --- | --- | --- | --- |
| [Extended](logo-extended.svg) | Hand beside stacked Byos- and Real, claim below | Introductions, covers | 200 px |
| [Standard](logo-standard.svg) | Hand beside a single baseline | Navigation, documentation | 180 px |
| [Icon](logo-icon.svg) | Hand and photo alone | App icon, compact headers, favicon | 24 px, 16 px for favicons |

Keep at least half the photo square’s side clear on all sides of the artwork.
For a launcher icon, center the symbol on Midnight and allow for the platform mask.
On busy photography, give the logo a solid background and its full clear space.
Keep the proportions, colors and orientation intact. Avoid shadows, extra borders and added security symbols.

All three SVGs have transparent backgrounds. The lettering consists of paths.
The default fills suit light surfaces. SVG viewers supporting `prefers-color-scheme` select the dark palette
in a dark context. Match the color scheme to the surface behind the logo.
For static exports or viewers without media queries, use these assignments explicitly.

| Part | Dark surface | Light surface |
| --- | --- | --- |
| Hand and Real | Sage | Pine |
| Byos-, claim | Cloud | Midnight |
| Photo | Butter with Butter stroke | Butter with Pine stroke |

## Color

Dark is the primary brand setting. Use the same layout, type hierarchy and emphasis in light mode.

| Color | Hex | Dark use | Light use |
| --- | --- | --- | --- |
| Midnight | `#171B1A` | Canvas, text on Sage | Main text |
| Charcoal | `#242A28` | Raised surface | Supporting text |
| Sage | `#91C6A4` | Primary action, links, focus | Decorative fill |
| Pine | `#356B4B` | Decorative fill | Primary action, links, focus |
| Cloud | `#F4F5F0` | Main text | Canvas, text on Pine |
| Mist | `#A6B0AA` | Supporting text, input outlines | Decorative dividers |
| Butter | `#F2D58A` | Photo in the mark, rare highlights | Accents with Midnight text |

Use one green action per view. Reserve Butter for a small detail such as the day's marker in Memories.
On light screens, group Cloud surfaces with spacing. Use Pine for boundaries needed to identify a control.

Primary buttons pair Midnight on Sage (8.95:1) or Cloud on Pine (5.71:1).
Mist on Charcoal gives 6.55:1. Mist on Cloud gives only 2.04:1, so use Charcoal for light-mode captions.
Target 4.5:1 for text and 3:1 for essential graphics, control edges and focus indicators.

## Typography

Use [Erode Semibold](https://www.fontshare.com/fonts/erode) for Real and headings.
Use [Recia Regular](https://www.fontshare.com/fonts/recia) for Byos-, the claim and everyday reading.
Let scale and space carry emphasis. Keep natural letter spacing and avoid synthetic weights.

| Role | Face | Size / line height in sp |
| --- | --- | --- |
| Welcome headline | Erode Semibold | 36 / 44 |
| Screen title | Erode Semibold | 28 / 36 |
| Section heading | Erode Semibold | 21 / 28 |
| Body, comments and text input | Recia Regular | 17 / 26 |
| Button and field label | Recia Regular | 16 / 22 |
| Time and supporting detail | Recia Regular | 14 / 20 |

Obtain both families directly from Fontshare. Keep the original files locally in `design/fonts/` as
`Erode-Semibold.ttf`, `Recia-Regular.ttf` and the accompanying `FFL.txt`.
The folder is excluded from Git under the [ITF Free Font License](https://www.fontshare.com/licenses/itf-ffl).

## Surfaces and controls

- Work in steps of 4 dp. Use 8 dp between related elements, 16 dp at screen edges and 24 dp between groups.
- Use 12 dp corners for fields and buttons, 20 dp for photos and sheets, and circles for avatars and the shutter.
- Keep feed posts on the canvas. Let space separate friends' posts. Reserve raised surfaces for temporary choices.
- Give the primary button a solid green fill, a verb label and at least 48 dp height. Let long labels wrap.
- Use a text button for secondary actions. Pair destructive actions with an explicit verb and a clear consequence.
- Keep field labels visible above entered values. Put errors beneath the affected field and preserve the input.
- Draw functional icons on a 24 dp grid with 2 dp strokes and round ends. Give them 48 dp touch targets.
- Show focus with a 2 dp contrasting ring and a 2 dp gap. Pair state colors with a shape or label.

## Photos and movement

In the feed, lead with the person's name and time. Show the two camera views together, then reactions and comments.
Keep faces and details visible. Let people inspect either view when an inset covers part of the image.
Keep controls over photos on a solid backing for predictable contrast.

For brand photography, choose a real moment with a trace of the person behind the camera.
A half-finished breakfast beside a sleepy portrait fits the daily ritual. Keep natural light and skin tones.
Keep the tilt of the logo square exclusive to the mark. Photos in the feed sit level.

Use a 120 ms fade for press feedback and a 200 ms ease-out for a sheet entering view.
Confirm a successful share only after the server accepts the post. Keep progress visible during the upload.
With reduced motion, show the final state immediately and announce it to assistive technology.

## Review a screen

- Can someone tell where a photo is going and who can see it before tapping Share?
- Can someone read a long server address and reach the main action at twice the default text size?
- Does each icon-only action have an accessible name? Hide decorative marks beside an equivalent label.
- Does the screen still make sense in grayscale, in both themes and with movement disabled?
