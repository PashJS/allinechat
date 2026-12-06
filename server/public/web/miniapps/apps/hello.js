"use strict";
(() => {
  // examples/hello/app.js
  async function main() {
    await Alline.ready;
    Alline.UI.setTitle("Hello");
    const heading = new AllineText({ text: "Hello \u{1F44B}", style: "title", align: "center" });
    const subtitle = new AllineText({
      text: `Running on ${Alline.platform}`,
      style: "caption",
      align: "center"
    });
    const name = new AllineField({
      label: "Your name",
      placeholder: "Type your name",
      maxLength: 40
    });
    const greeting = new AllineText({ text: "", muted: true, align: "center" });
    const save = new AllineButton("Save");
    const clear = new AllineButton({ text: "Clear", style: "secondary" });
    const stored = await Alline.Storage.get("name");
    if (typeof stored === "string" && stored) {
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
        await Alline.Storage.set("name", value);
        greeting.text = `Saved. Hello, ${value}!`;
      } catch (err) {
        if (err.code === "permission_denied") {
          await Alline.UI.alert("Hello needs permission to save data on your device.");
        } else {
          await Alline.UI.alert(`Could not save: ${err.message}`);
        }
      } finally {
        save.loading = false;
      }
    }
    clear.onClick(async () => {
      if (!await Alline.UI.confirm("Forget your saved name?", { confirm: "Forget" })) return;
      await Alline.Storage.remove("name");
      name.value = "";
      greeting.text = "";
      save.disabled = true;
    });
    Alline.root.add(
      new AllineColumn({ gap: 4 }).add(
        heading,
        subtitle,
        new AllineCard({ title: "Try it" }).add(
          name,
          greeting,
          new AllineRow({ gap: 2, justify: "between" }).add(clear, save)
        )
      )
    );
  }
  main().catch((err) => console.error("[Hello] failed to start:", err));
})();
