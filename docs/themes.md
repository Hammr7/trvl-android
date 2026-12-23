# Theme files

A theme can leave trvl as a file, be changed on a computer and come back. The file is a **design token file**: the Design Tokens
Community Group's [Format Module 2025.10](https://www.designtokens.org/TR/2025.10/format/) and
[Color Module 2025.10](https://www.designtokens.org/TR/2025.10/color/) (a W3C community group's final report, not a W3C standard).
Nothing in it is a format of trvl's own.

## Making a theme
1. Choose the theme to start from in Settings → Interface.
2. **Export** it: there, on a phone or tablet; for a TV, on the page of Configure from phone, which does the same. The file is the
   whole theme.
3. Change `$description` (the theme's name) and whatever you like. A value you delete goes back to Graphite's.
4. **Import** it in the same place. It is checked, kept beside trvl's own themes and used at once.

Importing a file with the name of an imported theme **replaces that theme**, so a file can be edited and tried again. trvl's own
themes are never replaced: a file still called "Terminal" comes in as "Terminal (2)". Twenty at most. Remove shows while an
imported theme is the chosen one.

## Example
Short on purpose; an exported file has every value.

```json
{
  "$description": "Red night",
  "brand": {
    "$type": "color",
    "ember": { "$value": { "colorSpace": "oklch", "components": [0.44, 0.16, 27] } }
  },
  "color": {
    "$type": "color",
    "background": { "$value": { "colorSpace": "srgb", "components": [0.04, 0.02, 0.02], "hex": "#0a0505" } },
    "accent-fill": { "$value": "{brand.ember}" },
    "accent-text": { "$value": { "colorSpace": "srgb", "components": [1, 0.6, 0.54], "hex": "#ff998a" } }
  },
  "radius": {
    "$type": "dimension",
    "medium": { "$value": { "value": 4, "unit": "px" } }
  },
  "layout": {
    "$extensions": { "com.trvl.app": { "menu": "top", "featured": false } }
  }
}
```

## Names
The standard says how a value is written, not what it is called. These are the names trvl reads; any other token may be there, for
others to refer to or for another tool, and is ignored.

| Token | Type | What it is |
|---|---|---|
| `color.background`, `.surface`, `.surface-high` | color | The screen, then what is on it, then what is on that |
| `color.panel` | color | Floating bars and panels; drawn translucent |
| `color.outline` | color | Lines around cards, buttons and sections |
| `color.accent-fill`, `.on-accent` | color | Behind what is chosen and the main action, and what is written on it |
| `color.accent-text` | color | The accent as text or an icon |
| `color.text` | color | Text; secondary text is the same, fainter |
| `color.focus`, `.on-focus` | color | Where the remote is, and what is written on it |
| `color.danger`, `.success` | color | Errors; what went well |
| `film.*` | color | The same thirteen, for the player. Only read in a light theme, and dark |
| `radius.extra-small`, `.tag`, `.small`, `.medium`, `.large`, `.extra-large` | dimension | Corners: labels, tags, options, cards, dialogs, big sheets. 0 to 48 px |
| `radius.button` | dimension | Buttons. From 100 px on they are half circles. Never the same as `radius.small`: it tells a button from an option |
| `font.family` | fontFamily | `sans-serif`, `serif` or `monospace`; in a list, the first of these. trvl brings no fonts of its own |
| `scale.spacing` | number | All the spacing, 0.7 (tight) to 1.3 (roomy) |
| `scale.poster` | number | Poster size, 0.8 to 1.3 |
| `glow.opacity` | number | The accent's glow in the corner of the screen, 0 to 0.5 |

A theme is light when its background is lighter than its text; nothing says it.

What the standard has no type for is in the group `layout`, in `$extensions` under `com.trvl.app`, the place it keeps for that:

| Name | Value | What it is |
|---|---|---|
| `menu` | `"side"`, `"top"` | Where the tabs are on a wide screen (a phone has them at the bottom) |
| `featured` | true, false | The big title over Home's rows (wide screens) |
| `captions` | true, false | Name and year under each poster |
| `outlined` | true, false | A line around every card and row |
| `zoom` | true, false | The focused card grows |
| `buttonCorner` | `"round"`, `"cut"` | The shape of `radius.button` |

## What is read of the standard
- `.tokens` and `.tokens.json` files, as `application/design-tokens+json` or `application/json`.
- Groups, types inherited from them, `$root`, `$extends`, `{group.token}` and JSON Pointer (`$ref`) references, inside values too.
- All fourteen colour spaces, `none` and `alpha` (trvl's colours must be opaque). A colour the screen can't show is cut to sRGB.
- `px` is Android's dp and `rem` is 16 of them, as the standard says.
- Exporting an imported theme gives back what its file said (references, other tools' `$extensions`, tokens trvl doesn't know) plus
  whatever it left out. Only the name may change, if it was taken.
- Not read: the Resolver Module (several themes in one file) and references to other files.

## What is refused
The message names the token. Nothing is saved unless the whole file is right.
- **What couldn't be read on screen:** WCAG AA, 4.5:1 for text, 7:1 for the main one and for what is on the focus, 3:1 for the focus
  against what is around it. trvl's own themes pass the same check (`ThemeFile.unreadable`, `ThemesTest`).
- A wrong type or value, a number out of range, a reference to nothing or in circles, a file with none of the names above.
- More than 48 KB without its spaces.

## For whoever changes the code
- `themes/DesignTokens.kt` reads the standard and knows nothing of trvl; `themes/ThemeFile.kt` turns tokens into an `AppTheme` and back;
  `themes/ThemeStore.kt` keeps the files (`files/themes/`) and words the refusals.
- **The file is untrusted.** Its nesting is measured before it is parsed (the parser calls itself for each level), and every step of
  following references is counted, so no file can close or hang the app. It holds values only: no code, links, fonts or images.
- The names above are a promise: people have files with them. Add, never rename. A new value in `AppTheme` needs its token here, in
  `ThemeFile` both ways, and a range.
- `ScreensTest` also walks the app in two imported themes at the ends of every range, so whatever is accepted fits on the screen.
- A theme file accepted once and refused by a later version is left out of the list, not deleted.
