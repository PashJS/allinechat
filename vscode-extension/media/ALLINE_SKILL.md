# Alline Mini Apps

> Generated from the Alline SDK registry (v0.3.0). Do not edit by hand.

## What a Mini App is

A Mini App is plain JavaScript. It has no HTML and no CSS, and it never
touches the DOM. You build the interface by creating Alline components and
adding them to `Alline.root`; Alline draws them with the native controls of
whatever it is running on — Compose on Android, SwiftUI on iOS, DOM on web.

This is the trade: you control the logic, Alline controls the presentation.
There is no way to inject styling, and that is deliberate — it is what makes
every Mini App look like part of Alline and survive an Alline redesign.

```js
const name = new AllineField({ label: 'Your name' });
const save = new AllineButton('Save');
save.onClick(async () => {
  await Alline.Storage.set('name', name.value);
  await Alline.UI.alert('Saved');
});
Alline.root.add(name, save);
```

## Files

| File | Purpose |
| --- | --- |
| `alline.json` | Manifest: `id`, `name`, `version`, `entry`, `permissions` |
| `app.js` | Your code. No imports, no build step. |

Setting `"publish": true` in the manifest is what makes a build eligible for
the store. Every Mini App is reviewed by Alline Advice before anyone can
install it — there is no self-publish path.

## Components

Every component is constructed with `new`. A single string argument is
shorthand for the component's main prop. Props are set by assignment and take
effect immediately — that is how live UI works.

### AllineText

A line or paragraph of text, styled by Alline.

| Prop | Type | |
| --- | --- | --- |
| `text` | `string` | **required** The text to show. |
| `style` | `'title' | 'heading' | 'body' | 'caption'` | Which Alline text style to use. Defaults to "body". |
| `align` | `'start' | 'center' | 'end'` | Horizontal alignment. |
| `muted` | `boolean` | Show in Alline's secondary text colour. |
| `weight` | `'regular' | 'bold'` | Override the style's own weight, e.g. a regular-weight caption for an artist under a song title. |
| `following` | `boolean` | Make this a section header that follows the scroll: it stays pinned to the top of the screen while its section is in view, then gets pushed off by the next one. |

### AllineButton

A button, drawn and animated by Alline.

| Prop | Type | |
| --- | --- | --- |
| `text` | `string` | Button label. Leave it out (with an icon) for a round icon-only button, e.g. play. |
| `label` | `string` | What an icon-only button does, read by screen readers ("Play", "Send"). |
| `style` | `'primary' | 'secondary' | 'destructive' | 'plain'` | Which Alline button style to use. "plain" is a quiet text action (Like, Reply). Defaults to "primary". |
| `disabled` | `boolean` | Whether the button can be pressed. |
| `loading` | `boolean` | Show Alline's loading indicator inside the button. |
| `icon` | `string` | An icon before the label. One of Alline's icon names: home, chat, search, discover, person, account, people, settings, history, clock, star, star-fill, heart, heart-fill, bookmark, add, play, pause, backward, forward, video, film, photo, camera, share, upload, download, bell, trash, link, refresh, close, check, edit, more, send, globe, lock, flag, sparkles, music, folder, filter, list, chart, eye, gift, tag. |
| `size` | `'regular' | 'small' | 'large'` | Small is for secondary actions beside content (Refresh, Delete). Large is for the one main action on a screen, like a player's play. Defaults to "regular". |

- `onClick(handler)` — The user pressed the button. Changing its icon (play → pause) animates.

### AllineField

A text input, drawn by Alline.

| Prop | Type | |
| --- | --- | --- |
| `placeholder` | `string` | Hint shown when empty. |
| `value` | `string` | Current text. |
| `label` | `string` | Label shown above the field. |
| `type` | `'text' | 'number' | 'password' | 'email' | 'multiline'` | What kind of input this is. Controls the on-screen keyboard. |
| `maxLength` | `number` | Maximum number of characters. |
| `disabled` | `boolean` | Whether the field can be edited. |
| `shape` | `'rounded' | 'pill'` | Pill gives the field fully round ends, like a comment or search bar. Defaults to "rounded". |
| `focused` | `boolean` | Set true to put the cursor in the field (e.g. after tapping Reply). Set false first to focus it again. |

- `onChange(handler)` — The text changed. The new value is on the event.
- `onSubmit(handler)` — The user pressed enter or the keyboard's done key.

### AllineImage

An image, sized and clipped by Alline.

| Prop | Type | |
| --- | --- | --- |
| `src` | `string` | **required** An asset packaged with your Mini App, an Alline URL, or a song's artwork from Alline.Music. |
| `alt` | `string` | Description for screen readers. |
| `shape` | `'square' | 'rounded' | 'circle'` | How Alline clips the image. Defaults to "rounded". |
| `fit` | `'cover' | 'contain'` | How the image fills its box. |
| `size` | `'small' | 'medium' | 'large'` | A square: small (48) for list rows, medium (72), large fills the width (cover art, a hero). Omit for the image's own size. |

### AllineChart

A chart Alline draws from your numbers. Reassign `values` and it animates to the new shape, so a live figure is just an assignment on a timer.

| Prop | Type | |
| --- | --- | --- |
| `values` | `number[]` | **required** The numbers to plot, in order. |
| `labels` | `string[]` | One label per value, along the bottom. |
| `type` | `'line' | 'bar' | 'area'` | Which shape to draw. Defaults to "line". |
| `color` | `'blue' | 'orange' | 'aqua' | 'yellow' | 'magenta' | 'green' | 'violet' | 'red'` | Which of Alline's chart colours to use. Not a hex value: the palette is validated for colour-blind separation and for contrast in both themes, so picking a slot keeps that guarantee. Defaults to "blue". |
| `title` | `string` | Heading above the chart. |
| `caption` | `string` | Small note under the chart. |
| `unit` | `string` | Appended to displayed values, e.g. "ms" or "%". |

- `onSelect(handler)` — The user tapped a point. The index and value are on the event.

### AllineDropdown

A menu of options, presented the way Alline presents menus on each platform.

| Prop | Type | |
| --- | --- | --- |
| `options` | `string[]` | **required** The options to offer. |
| `selected` | `number` | Index of the selected option. |
| `placeholder` | `string` | Shown when nothing is selected. |

- `onSelect(handler)` — The user picked an option. The index is on the event.

### AllineCard

A grouped surface, with Alline's corner radius and elevation.

| Prop | Type | |
| --- | --- | --- |
| `title` | `string` | Optional heading for the card. |

### AllineList

A vertical list with Alline's separators and scrolling behaviour.

### AllineRow

Lays its children out horizontally.

| Prop | Type | |
| --- | --- | --- |
| `gap` | `number` | Space between children, in Alline spacing units. |
| `align` | `'start' | 'center' | 'end' | 'stretch'` | Vertical alignment of the children. |
| `justify` | `'start' | 'center' | 'end' | 'between'` | How spare horizontal space is distributed. |
| `wrap` | `boolean` | Allow children to wrap onto more lines. |

- `onClick(handler)` — The row was tapped (not a button inside it). Listening makes the row pressable, like a list item.

### AllineColumn

Lays its children out vertically.

| Prop | Type | |
| --- | --- | --- |
| `gap` | `number` | Space between children, in Alline spacing units. |
| `align` | `'start' | 'center' | 'end' | 'stretch'` | Horizontal alignment of the children. |
| `justify` | `'start' | 'center' | 'end' | 'between'` | How spare vertical space is distributed. |
| `narrow` | `boolean` | Cap the width at a comfortable form width, centred — for forms and reading on wide screens. |
| `line` | `boolean` | Indent the column behind a thin line on its leading side — for a quote. |
| `branch` | `boolean` | Draw a thread line into each child: from above it, curving into a small avatar at its top-left, and on down to the next child — stopping at the last. Pair it with a rail above, offset by a small avatar. |
| `rail` | `boolean` | Run a thin line down from below its content to the bottom of the row it sits in. Put an avatar in it and the line joins a comment to the replies beside it. |

### AllineGrid

Lays its children out in equal columns, wrapping onto new rows. On a narrow screen Alline uses fewer columns rather than squeezing tiles too small to use.

| Prop | Type | |
| --- | --- | --- |
| `columns` | `number` | Columns when there is room, 1–6. Defaults to 3. |
| `gap` | `number` | Space between tiles, in Alline spacing units. |

### AllineChips

A row of selectable pills, e.g. categories or filters. Scrolls sideways when they do not fit.

| Prop | Type | |
| --- | --- | --- |
| `options` | `string[]` | **required** The labels, in order. |
| `selected` | `number` | Index of the selected chip. Alline updates it when the user taps. |

- `onChange(handler)` — The user picked a chip. The new index is on the event.

### AllineIcon

One of Alline’s icons on its own, sized to sit inline with text.

| Prop | Type | |
| --- | --- | --- |
| `name` | `string` | **required** Which icon. One of Alline's icon names: home, chat, search, discover, person, account, people, settings, history, clock, star, star-fill, heart, heart-fill, bookmark, add, play, pause, backward, forward, video, film, photo, camera, share, upload, download, bell, trash, link, refresh, close, check, edit, more, send, globe, lock, flag, sparkles, music, folder, filter, list, chart, eye, gift, tag. |
| `size` | `'small' | 'medium' | 'large'` | 12, 18 or 24 px. Defaults to "medium". |
| `muted` | `boolean` | Draw it in the secondary text colour, to sit beside a muted caption. |

### AllineAvatar

A person's round profile picture, with Alline's initials fallback when there is no picture.

| Prop | Type | |
| --- | --- | --- |
| `src` | `string` | An Alline image URL, e.g. a Shared item’s authorAvatar. |
| `name` | `string` | Their name: read by screen readers and used for the initials fallback. |
| `size` | `'small' | 'medium' | 'large'` | 24, 36 or 56 px. Defaults to "medium". |

### AllineModal

A sheet Alline presents over your Mini App, using each platform's own sheet behaviour.

| Prop | Type | |
| --- | --- | --- |
| `title` | `string` | Title shown at the top of the sheet. |
| `open` | `boolean` | Whether the sheet is showing. It slides in and out. |
| `size` | `'auto' | 'full'` | Full covers the whole screen and scrolls, like a now-playing screen, with a chevron at the top to close it. Defaults to "auto" (a sheet as tall as its content). |
| `ambient` | `string` | An image (e.g. a song's artwork) whose main colours Alline paints behind the sheet, drifting slowly. Text and icons on it turn white. |

- `onClose(handler)` — The user dismissed the sheet.

### AllineMusicProgress

The playing position of a song, the way Apple Music shows it: a thin bar with the time played on the left and the time left on the right. Alline draws it from its own player, so it moves on its own while `song` is the one playing, and the listener can drag it to skip around.

| Prop | Type | |
| --- | --- | --- |
| `song` | `string` | **required** The id of the song (AllineSong.id) this bar follows. While another song plays, it rests at the start. |
| `durationMs` | `number` | Length to show before the song starts playing. Defaults to 30 seconds, a preview's length. |

### AllineBackButton

The way out of your Mini App. Alline draws one in the corner automatically; add this anywhere and yours replaces it, wherever and however you put it.

| Prop | Type | |
| --- | --- | --- |
| `visible` | `boolean` | Whether the control is showing. |
| `placement` | `'corner' | 'inline'` | Where it sits. "corner" floats it over the top-left, where Alline puts its own. "inline" is the default for one you place yourself: it goes in the layout, exactly where you added it. |
| `icon` | `'chevron' | 'arrow' | 'close' | 'none'` | Which mark to draw. Use "none" with a label for a text-only control. |
| `label` | `string` | Text beside the icon. Omit for icon only. |
| `style` | `'glass' | 'plain' | 'text'` | How it is drawn: Alline's glass circle, a plain surface, or bare text. |

- `onClick(handler)` — The user went back.

### AllineFooter

A tab bar pinned to the bottom, with one page per tab. Alline draws the bar the way that platform draws tab bars and switches pages when the user taps; you design what is inside each page.

| Prop | Type | |
| --- | --- | --- |
| `options` | `string[]` | **required** The tab labels, in order. |
| `icons` | `string[]` | One icon name per tab. Omit for labels only. One of Alline's icon names: home, chat, search, discover, person, account, people, settings, history, clock, star, star-fill, heart, heart-fill, bookmark, add, play, pause, backward, forward, video, film, photo, camera, share, upload, download, bell, trash, link, refresh, close, check, edit, more, send, globe, lock, flag, sparkles, music, folder, filter, list, chart, eye, gift, tag. |
| `selected` | `number` | Index of the open tab. Assign it to change tabs yourself; Alline updates it when the user taps. |

- `onChange(handler)` — The user switched tabs. The new index is on the event.

### AllineVideo

A video, played by Alline's own player.

| Prop | Type | |
| --- | --- | --- |
| `src` | `string` | **required** An Alline media URL, an asset packaged with your Mini App, or an https:// URL. |
| `poster` | `string` | Still frame to show before playback starts. |
| `title` | `string` | Shown over the player and read by screen readers. |
| `autoplay` | `boolean` | Start muted playback when it comes on screen. |
| `loop` | `boolean` | Restart when it reaches the end. |
| `muted` | `boolean` | Start without sound. |
| `shape` | `'square' | 'rounded'` | How Alline clips the player. Defaults to "rounded". |
| `thumbnail` | `boolean` | Show a still preview with a play mark instead of a player. Tapping it raises `click` — open your own watch page from there. |

- `onPlay(handler)` — Playback started.
- `onEnded(handler)` — Playback reached the end.
- `onClick(handler)` — A thumbnail was tapped.

### AllineSpacer

Flexible empty space that pushes siblings apart.

| Prop | Type | |
| --- | --- | --- |
| `size` | `number` | Fixed size in Alline spacing units. Omit to expand. |

### AllineEmptyState

What a screen shows when there is nothing to show yet, or it could not load: an icon, a title and a line of explanation, centred. Add a button as a child to offer the next step.

| Prop | Type | |
| --- | --- | --- |
| `title` | `string` | **required** The headline, e.g. "No clips yet". |
| `message` | `string` | One or two sentences on why, and what to do. |
| `icon` | `string` | Drawn large above the title. One of Alline's icon names: home, chat, search, discover, person, account, people, settings, history, clock, star, star-fill, heart, heart-fill, bookmark, add, play, pause, backward, forward, video, film, photo, camera, share, upload, download, bell, trash, link, refresh, close, check, edit, more, send, globe, lock, flag, sparkles, music, folder, filter, list, chart, eye, gift, tag. |
| `loading` | `boolean` | Show Alline's loading indicator in place of the icon. |

## APIs

Every call returns a Promise. A call whose permission the user denies rejects
— it does not resolve with a default, so you can tell the difference.

| Call | Permission | |
| --- | --- | --- |
| `Alline.User.getUserId()` | — | The current user's stable id for this Mini App. |
| `Alline.User.getUsername()` | — | The current user's Alline username. |
| `Alline.User.getDisplayName()` | — | The current user's display name, which may differ from the username. |
| `Alline.User.getAvatar()` | — | A URL for the current user's profile photo, or null if they have none. |
| `Alline.User.getLanguage()` | — | The user's Alline language as a BCP-47 tag, e.g. "en" or "tr". |
| `Alline.User.getTheme()` | — | The theme Alline is currently using. |
| `Alline.Storage.get(key)` | `storage` | Read a value this Mini App previously stored. Resolves to undefined if absent. |
| `Alline.Storage.set(key, value)` | `storage` | Store a value for this Mini App. |
| `Alline.Storage.remove(key)` | `storage` | Delete a stored value. |
| `Alline.Storage.keys()` | `storage` | List every key this Mini App has stored. |
| `Alline.Notifications.throw(text, options)` | `notifications` | Send the user a notification from this Mini App. |
| `Alline.Contacts.getList()` | `contacts` | The user's Alline contacts. |
| `Alline.UI.alert(text, options)` | — | Show an Alline-styled alert and resolve when it is dismissed. |
| `Alline.UI.confirm(text, options)` | — | Ask the user to confirm something. Resolves true if they accept. |
| `Alline.UI.setTitle(title)` | — | Set the title Alline shows in the Mini App header. |
| `Alline.UI.close()` | — | Close this Mini App and return the user to Alline. |
| `Alline.Media.pickImage(options)` | `media` | Let the user pick photos for this Mini App. Resolves to what they chose, or an empty array if they cancelled. |
| `Alline.Media.pickVideo(options)` | `media` | Let the user pick videos for this Mini App. Resolves to what they chose, or an empty array if they cancelled. |
| `Alline.Media.upload(file)` | `media` | Upload a picked file to Alline and get back a durable URL you can store and share. |
| `Alline.Shared.add(collection, value)` | — | Post an item everyone using this Mini App can see. |
| `Alline.Shared.list(collection, options)` | — | Read a shared collection, newest first. |
| `Alline.Shared.remove(collection, id)` | — | Delete an item. Resolves false if it was not yours to delete. |
| `Alline.Music.search(query, options)` | — | Search the Apple Music catalogue for songs. |
| `Alline.Music.lookup(id)` | — | One song by its id. Resolves null if the store no longer has it. |
| `Alline.Music.charts(options)` | — | The most played songs on Apple Music right now, in the user's country. |
| `Alline.Music.play(song, options)` | — | Play the song's 30-second preview — and, given a queue, carry on through it. Alline shows its own mini player while music plays. Resolves when playback ends, or "stopped" if it is stopped or replaced. |
| `Alline.Music.pause()` | — | Pause the music. Resolves false if nothing was playing. |
| `Alline.Music.resume()` | — | Carry on after Music.pause. Resolves false if there is nothing to resume. |
| `Alline.Music.next()` | — | Skip to the next song in the queue. Resolves false at the end of it. |
| `Alline.Music.previous()` | — | Back to the previous song in the queue (or the start of this one). |
| `Alline.Music.stop()` | — | Stop the preview that is playing. Resolves false if nothing was. |
| `Alline.Music.open(song)` | — | Open the song in Apple Music (the app if it is installed, the web page otherwise). |
| `Alline.Chat.share(content)` | `chat` | Let the user share content from this Mini App into a chat they pick. |
| `Alline.Watch.start(media)` | — | Start an Alline WatchTogether with someone the user picks, playing this video for both of them. |
| `Alline.Payments.subscribe(productId)` | — | **not implemented yet** — Start an Alline-run purchase flow. Resolves true if the user now owns it. |
| `Alline.Payments.owns(productId)` | — | **not implemented yet** — Check whether the user owns a product or subscription. |

## Permissions

Declare in `alline.json`. Alline asks the user the first time you call, and
asks again if they revoke it. You cannot prompt, phrase, or pre-empt it.

| Permission | What the user is told |
| --- | --- |
| `contacts` | This Mini App will be able to see the names and usernames of people in your contacts. |
| `notifications` | This Mini App will be able to send you notifications from Alline. |
| `storage` | This Mini App will be able to store its own data. It cannot read data belonging to Alline or to other Mini Apps. |
| `media` | This Mini App will be able to see photos and videos you pick for it. It cannot browse your gallery on its own. |
| `camera` | This Mini App will be able to take photos or video while you are using it. |
| `microphone` | This Mini App will be able to record audio while you are using it. |
| `location` | This Mini App will be able to see where you are while you are using it. |
| `chat` | This Mini App will be able to send to, or read from, chats you explicitly pick. It can never read your other conversations. |

## Rules that will bite you

- **No network.** The sandbox has `default-src 'none'`. `fetch`, `XMLHttpRequest`
  and WebSocket do not work. Everything goes through `Alline.*`.
- **No DOM.** There is no `document`. Build UI with components.
- **Props must be JSON.** Functions, class instances and DOM objects are rejected.
- **Arrays are compared by value.** Reassigning an array with new contents
  updates the UI, so `chart.values = data` works after `data.push(...)`.
- **A leaf takes no children.** Only containers accept `.add()`.
- **Unknown props throw.** A typo is an error, not a silent no-op.
