# Hunlov

![Hunlov](logo-standard.svg)

Hunlov is a daily photo check-in for friends and family. Each group chooses its server and who runs it.
Write **Hunlov** with a capital H. Keep the name together and use it without a tagline.

## The chicken

The open beak calls the group together. The eye is a camera lens. Its cream rim and two reflections
keep the expression readable when the chicken is small. The four curves of the comb lean into the call.

![Camera chicken](logo-icon.svg)

| Artwork | Where to use it | Minimum width |
| --- | --- | --- |
| [Icon](logo-icon.svg) | App launcher, compact toolbar, favicon | 24 px, 16 px for favicons |
| [Horizontal](logo-standard.svg) | Navigation, invitations, administration | 132 px |
| [Stacked](logo-extended.svg) | Sign-in, covers and introductions | 128 px |

Keep a clear margin of at least one lens radius. Keep the beak pointing right and the lettering level.
Give the chicken a plain background. Keep the full silhouette inside the launcher mask.
Use the icon alone when a nearby heading already names Hunlov.
For accessible names, use “Hunlov” or “Hunlov home” for a home link. Hide decorative repeats from screen readers.

The transparent SVGs are the masters. “Hun” uses Recia Regular and “lov” uses Erode Semibold as outlines.
Align the baselines and match the lowercase heights. Keep the two parts together in a single color.
The wordmark defaults to Cream and switches to Ink on a light surface via the embedding color scheme.
For static exports choose the correct scheme before rendering. Keep the chicken in full color in both modes.

![Stacked Hunlov logo](logo-extended.svg)

## Color and light

Dark is the primary setting. Give photos a quiet, warm backdrop and use apricot for the main action.
Keep the same hierarchy in the light alternative. Never tint user photos.

| Role | Dark | Light |
| --- | --- | --- |
| Canvas | Espresso `#1B1412` | Cream `#FFEDD7` |
| Raised surface | Cocoa `#2B201C` | White `#FFFFFF` |
| Text | Cream `#FFEDD7` | Ink `#2A1B13` |
| Supporting text | Oat `#CDB9AA` | Cocoa `#2B201C` |
| Actions, links and focus | Apricot `#FFA45F` | Rust `#923515` |
| Text on an action | Espresso `#1B1412` | Cream `#FFEDD7` |

Espresso on Apricot gives 9.28:1, Oat on Cocoa gives 8.38:1 and Cream on Rust gives 6.69:1.
Aim for at least 4.5:1 for text and 3:1 for essential graphics. Pair status colors with words.
Reserve comb red `#C73A24` and feather orange `#F28E42` for artwork. Use beak gold `#FFB63E`
for occasional highlights on dark backgrounds.

## Type and layout

Use [Erode Semibold](https://www.fontshare.com/fonts/erode) (600) for headings and emphasis.
Use [Recia Regular](https://www.fontshare.com/fonts/recia) (400) for reading and controls.
Keep both faces upright with natural tracking. Avoid synthetic italics and weights.

Run `./design/fonts.sh` from the repository root with Bash 4+, curl, unzip and sha256sum.
It fetches the original TTFs and license from Fontshare, verifies their checksums and installs them locally.
Keep the files out of Git. See the [ITF Free Font License](https://www.fontshare.com/licenses/itf-ffl).

Set web body text at 16–18 px with 1.5–1.65 line spacing. Keep paragraphs around 55–70 characters wide.
Use sentence case and one prominent action per view. Give the primary photo the most space on small screens.

## Voice

Use familiar words. “Who runs this server?” is a useful question to answer before someone joins.
Show the server address and audience before sharing. Tell people what the operator can access and
when photos expire. Never promise that a picture is private or permanent without explaining the limits.
