  /**
 * Hello — the Alline Mini App starter.
 *
 * Plain JavaScript. No imports, no build config, no HTML. `Alline` and the `Alline*`
 * component classes are already there; Alline decides what they look like on each
 * platform, and this file only decides what happens.
 */

async function main() {
  // Alline hands over the user's context (theme, language, permissions) first.
  await Alline.ready;

  Alline.UI.setTitle('Hello');

  const heading = new AllineText({ text: 'Hello 👋', style: 'title', align: 'center' });
  const subtitle = new AllineText({
    text: `Running on ${Alline.platform}`,
    style: 'caption',
    align: 'center',
  });

  const name = new AllineField({
    label: 'Your name',
    placeholder: 'Type your name',
    maxLength: 40,
  });

  const greeting = new AllineText({ text: '', muted: true, align: 'center' });

  const save = new AllineButton('Save');
  const clear = new AllineButton({ text: 'Clear', style: 'secondary' });

  // Restore whatever was stored last time. `storage` is declared in alline.json —
  // without it this call is rejected by Alline, not by this code.
  const stored = await Alline.Storage.get('name');
  if (typeof stored === 'string' && stored) {
    name.value = stored;
    greeting.text = `Welcome back, ${stored}.`;
  }

  name.onChange(({ value }) => {
    save.disabled = value.trim().length === 0;
  });
  save.disabled = true;

  name.onSubmit(() => save.disabled || doSave());
  save.onClick(doSave);

  async function doSave() {
    const value = name.value.trim();
    if (!value) return;

    save.loading = true;
    try {
      await Alline.Storage.set('name', value);
      greeting.text = `Saved. Hello, ${value}!`;
    } catch (err) {
      // Every rejected Alline call throws an Alline.Error with a `.code`, so this
      // can branch on the reason instead of matching on message text.
      if (err.code === 'permission_denied') {
        await Alline.UI.alert('Hello needs permission to save data on your device.');
      } else {
        await Alline.UI.alert(`Could not save: ${err.message}`);
      }
    } finally {
      save.loading = false;
    }
  }

  clear.onClick(async () => {
    if (!(await Alline.UI.confirm('Forget your saved name?', { confirm: 'Forget' }))) return;
    await Alline.Storage.remove('name');
    name.value = '';
    greeting.text = '';
    save.disabled = true;
  });

  Alline.root.add(
    new AllineColumn({ gap: 4 }).add(
      heading,
      subtitle,
      new AllineCard({ title: 'Try it' }).add(
        name,
        greeting,
        new AllineRow({ gap: 2, justify: 'between' }).add(clear, save),
      ),
    ),
  );
}

main().catch((err) => console.error('[Hello] failed to start:', err));
