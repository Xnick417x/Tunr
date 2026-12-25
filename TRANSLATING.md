# Translating Tunr

Tunr's text comes from two places.

## Text shared with Aeri

Most of it, in 23 languages, is written by the translators of [Aeri](https://github.com/grapedjuice/ytm-rs), in `locales/`. Please send corrections to these [to Aeri](https://github.com/grapedjuice/ytm-rs/blob/main/TRANSLATING.md). Both apps then get them.

After a change in `locales/`, this puts it into the app:

```sh
python3 android/strings.py
```

It writes the `shared.xml` files, so don't edit those by hand.

## Text only Tunr has

This is in `android/app/src/main/res/values/strings.xml`, and is only in English so far. To translate it:

1. Copy the file into the folder of your language, such as `values-de/strings.xml` or `values-pt-rBR/strings.xml`.
2. Remove the lines marked `translatable="false"`, and translate the text between the tags.
3. Keep `%1$s` and `%2$s` as they are. The app fills them in, and you can move them within the sentence.
4. Write an apostrophe as `\'`.
5. Open a pull request. A file with only some of the lines is fine: the rest shows in English.

Keep it short, because phones have little room. Song titles and names of shelves, such as "Quick picks", come from YouTube Music.
