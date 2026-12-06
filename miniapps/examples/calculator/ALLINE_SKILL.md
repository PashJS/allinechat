# Alline Mini Apps

> Generated from the Alline SDK registry (v0.1.0). Do not edit by hand.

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
| `following` | `boolean` | Make this a section header that follows the scroll: it stays pinned to the top of the screen while its section is in view, then gets pushed off by the next one. |

### AllineButton

A button, drawn and animated by Alline.

| Prop | Type | |
| --- | --- | --- |
| `text` | `string` | **required** Button label. |
| `style` | `'primary' | 'secondary' | 'destructive'` | Which Alline button style to use. Defaults to "primary". |
| `disabled` | `boolean` | Whether the button can be pressed. |
| `loading` | `boolean` | Show Alline's loading indicator inside the button. |

- `onClick(handler)` — The user pressed the button.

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

- `onChange(handler)` — The text changed. The new value is on the event.
- `onSubmit(handler)` — The user pressed enter or the keyboard's done key.

### AllineImage

An image, sized and clipped by Alline.

| Prop | Type | |
| --- | --- | --- |
| `src` | `string` | **required** An asset packaged with your Mini App, or an Alline URL. |
| `alt` | `string` | Description for screen readers. |
| `shape` | `'square' | 'rounded' | 'circle'` | How Alline clips the image. Defaults to "rounded". |
| `fit` | `'cover' | 'contain'` | How the image fills its box. |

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

### AllineColumn

Lays its children out vertically.

| Prop | Type | |
| --- | --- | --- |
| `gap` | `number` | Space between children, in Alline spacing units. |
| `align` | `'start' | 'center' | 'end' | 'stretch'` | Horizontal alignment of the children. |
| `justify` | `'start' | 'center' | 'end' | 'between'` | How spare vertical space is distributed. |

### AllineModal

A sheet Alline presents over your Mini App, using each platform's own sheet behaviour.

| Prop | Type | |
| --- | --- | --- |
| `title` | `string` | Title shown at the top of the sheet. |
| `open` | `boolean` | Whether the sheet is showing. |

- `onClose(handler)` — The user dismissed the sheet.

### AllineBackButton

Alline's own back control, placed where that platform puts back.

| Prop | Type | |
| --- | --- | --- |
| `visible` | `boolean` | Whether the control is showing. |

- `onClick(handler)` — The user went back.

### AllineSpacer

Flexible empty space that pushes siblings apart.

| Prop | Type | |
| --- | --- | --- |
| `size` | `number` | Fixed size in Alline spacing units. Omit to expand. |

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
| `Alline.Chat.share(content)` | `chat` | **not implemented yet** — Let the user share content from this Mini App into a chat they pick. |
| `Alline.Media.pickImage(options)` | `media` | **not implemented yet** — Let the user pick photos for this Mini App. |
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
