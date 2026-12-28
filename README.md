# Sundial: Icon Pack

![Made with Claude](https://img.shields.io/badge/CLAUDE-VIBECODED?style=for-the-badge&logo=claude&label=VIBECODED&labelColor=%23333333&color=%23de7356)

<p align="center"><img src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Sundial app icon" width="128"></p>

An icon pack for Android: round icons in the colors of each app, with a white logo that throws a long shadow.
It has 57,716 icons for 54,802 apps, and the app can recolor all of them.
It has no internet permission, no ads and no tracking.

<p align="center"><img src="docs/icons.png" alt="Sixty icons of the pack: well-known apps, folders, calendar days, letters and app drawer" width="830"></p>

## Sections

- **[Features](#features)**
- **[Requirements](#requirements)**
- **[Install](#install)**
- **[Using it](#using-it)**
- **[Your own colors](#your-own-colors)**
- **[Permissions](#permissions)**
- **[Known limitations](#known-limitations)**
- **[Building](#building)**
- **[License](#license)**

## Features

- **One look**: the light always comes from the top left, the shadow falls to the bottom right, and all logos have about
  the same size.
- **Vector icons**: every icon is a drawing, not a picture, so it is sharp at any size.
- **More than apps**: folders by category, a calendar for each day of the month, symbols, letters and icons for the app
  drawer.
- **A clock that runs**: 16 clock icons show the real time in launchers that support it, such as Lawnchair, Kvaesitso and
  Neo Launcher.
- **No gaps**: apps that the pack does not know get a matching background, if the launcher supports it. In your own icon
  pack they get an icon that the phone draws from their own one.
- **Alternatives**: many apps have more than one icon.
- **Search**: by the name or the id of an app, without accents and in any part of a word.
- **Own colors**: background, logo, shadow, shape and size of all icons, with a preview of the apps on your phone. See
  [Your own colors](#your-own-colors).

## Requirements

- Android 7.0 (API 24) or newer
- A launcher that can use icon packs, such as Lawnchair, Nova, Smart Launcher, Niagara or KISS. The page **Apply** in the
  app lists more.

The colors of the system need Android 12, and icons that the launcher cuts into its own shape need Android 8.

## Install

The app is in my own F-Droid repository, not on f-droid.org.

1. In the F-Droid app open **Settings → Repositories → +** and add the address shown at
   [droid.elevated.red](https://droid.elevated.red).
2. Install **Sundial: Icon Pack**. Updates then arrive like those of any other app.

Or download the APK from the [latest release][releases] and open it on the phone. Both are the same file, so either one
updates the other.

## Using it

| To do this | Do that |
|---|---|
| Use the icons | Open **Apply** and tap your launcher. If it is not listed, look for the icon pack in the settings of the launcher |
| Get rid of white circles around the icons | Your launcher adds them. In Lawnchair: **Settings → General → Advanced icon settings**, switch off **Reshape unthemed icons** |
| Find an icon | Open **Icons** and type a name or an app id |
| See the alternatives | Tap an icon. They are below it |
| Change the colors | Open **Colors** and tap a look or a setting |
| Use the changed icons | **Colors → Create icon pack**, then choose **Sundial (own colors)** in your launcher |
| Use another icon for one app | Tap it in **Icons**, then **Use for …**. It counts for your own icon pack |
| See the real time on the clock icon | In the launcher, choose an icon from Sundial for your clock app, under **Clocks that show the time**. They are not part of your own icon pack |
| Get an icon as a picture | Tap it, then **Share as a picture** |
| Report a problem | **Settings → Share the log**, and attach the file to an [issue][issues]. It names your phone model and your launcher, and apps whose icon could not be drawn |

## Your own colors

| Part | What you can choose |
|---|---|
| Background | As in the real icon, 1 to 4 colors of the app, 1 to 4 colors from the color wheel, dark, light, light by day and dark at night, or the colors of the system. Two or more colors make a gradient |
| Logo | White, dark, the one that is easier to see, the colors of the app, your own or those of the system, at 70 to 130% of the size |
| Shadow | 25 to 400% of the standard strength. Its direction is always the same |
| Colors of the apps | Strength, brightness, hue, and the color for apps that are only black, white or gray |
| Shape and size | 12 shapes or the one of your launcher, 80 to 112% of the size, with or without a ring |

There are ready-made looks to begin with, and you can save your own.

<p align="center"><img src="docs/looks.png" alt="Fourteen looks for the same twelve icons: colors of the apps, dark, light, system colors, black and white, other shapes" width="830"></p>

A launcher can only read finished icons out of an installed app. So Sundial writes the icons in your colors into a second,
small icon pack without any code and gives it to Android's installer. It contains the icons for the apps on your phone, or
all of them if you want. For an app that the pack does not know, the phone cuts the logo out of its icon and draws a new one.

The second pack is signed with a key that is made on your phone and never leaves it. If you uninstall Sundial, the key is
gone. Then remove **Sundial (own colors)** too before you create a new one.

## Permissions

| Permission | What for |
|---|---|
| Install, update and remove apps | Your own icon pack. Android asks you before it installs or removes it, and may update it without asking |
| Notifications | How far your own icon pack is. The app asks for this only before it creates one with all icons |
| Run in the background, keep the phone awake | Creating an icon pack with all icons takes some minutes |
| Storage | Your wallpaper behind the icons on the first page, on Android 9 and older only. You can say no |

There is no internet permission. Links open in your browser.

## Known limitations

- The app is in English only.
- Launchers find the icon of an app by the name of its start screen. For some apps the pack only knows the app id. They get
  their icon in your own icon pack, or when you choose it in the launcher.
- Your own icon pack does not grow by itself. When there are new apps on the phone, the page **Colors** says so and
  offers to create it again.
- An icon that the phone draws itself is simpler than those of the pack. If it finds no logo in the real icon, that one
  stands small on the circle.
- Google plans to let phones install only apps of developers that it has checked, [from 2027 on in all
  countries][verification]. An icon pack that was made on your phone cannot be registered there. You then need the
  setting for unverified apps in the developer options of Android. It counts after one day.

## Building

You need JDK 21 and the Android SDK with platform 37. With all icons a build takes some minutes and about 7 GB of memory.

```sh
./gradlew :engine:test :app:testReleaseUnitTest    # tests of the colors, the second pack and the search
./gradlew assembleRelease                          # app/build/outputs/apk/release/
```

| Folder | What is in it |
|---|---|
| `app/` | The app, made with [Blueprint][blueprint], and the pages **Icons** and **Colors** |
| `app/src/main/icons/` | The icons and their gradients. They lie outside of `res/`, because Android's build tools cannot handle this many there |
| `engine/` | Recolors the icons, writes and signs the second pack. Plain Kotlin without Android |
| `tools/` | Python scripts that make the icons and lists |

The release APK is signed with your machine's debug key. To use your own, set `SUNDIAL_KEYSTORE`,
`SUNDIAL_KEYSTORE_PASSWORD`, `SUNDIAL_KEY_ALIAS` and `SUNDIAL_KEY_PASSWORD`, or put `storeFile`, `storePassword`, `keyAlias`
and `keyPassword` in `~/.android/shadow/release.properties`. An APK signed with another key does not install over a
release from this page.

## License

[Creative Commons Attribution-ShareAlike 4.0][cc-by-sa], see [LICENSE](LICENSE), because the app is made with Blueprint.

All drawings were changed for this icon pack. The texts of Apache 2.0, MIT and
the Open Font License are in [licenses](licenses) and in the app.

| Used in the app | By | License |
|---|---|---|
| [Blueprint][blueprint] | Jahir Fiquitiva | [CC BY-SA 4.0][cc-by-sa] |
| [Lawnicons](https://github.com/LawnchairLauncher/lawnicons) | Lawnchair team | [Apache 2.0](licenses/Apache-2.0.txt) |
| [Arcticons](https://github.com/Arcticons-Team/Arcticons) | Donnnno and the Arcticons team | [CC BY-SA 4.0][cc-by-sa] |
| [Simple Icons](https://simpleicons.org) | Simple Icons contributors | [CC0 1.0][cc0] |
| [Material Symbols](https://fonts.google.com/icons) | Google | [Apache 2.0](licenses/Apache-2.0.txt) |
| [game-icons.net](https://game-icons.net) | Lorc, Delapouite and [others](https://github.com/game-icons/icons/blob/master/license.txt) | [CC BY 3.0][cc-by-3] |
| [Nunito](https://github.com/googlefonts/nunito), for letters and calendar days | The Nunito Project Authors | [OFL 1.1](licenses/OFL-1.1.txt) |
| [Font Awesome Free](https://fontawesome.com) | Fonticons, Inc. | [CC BY 4.0][cc-by] |
| [Streamline Logos](https://www.streamlinehq.com) | Streamline | [CC BY 4.0][cc-by] |
| [Entypo+](https://www.entypo.com) | Daniel Bruce | [CC BY-SA 4.0][cc-by-sa] |
| [CoreUI Brands](https://github.com/coreui/coreui-icons) | creativeLabs Łukasz Holeczek | [CC0 1.0][cc0] |
| [Mage Icons](https://github.com/Mage-Icons/mage-icons) | MageIcons | [Apache 2.0](licenses/Apache-2.0.txt) |
| [MingCute](https://github.com/Richard9394/MingCute) | MingCute Design | [Apache 2.0](licenses/Apache-2.0.txt) |
| [Remix Icon](https://github.com/cyberalien/RemixIcon) | Remix Design | [Apache 2.0](licenses/Apache-2.0.txt) |
| [Akar Icons](https://github.com/artcoholic/akar-icons) | Arturo Wibawa | [MIT](licenses/MIT.txt) |
| [Boxicons](https://github.com/box-icons/boxicons-core) | Boxicons | [MIT](licenses/MIT.txt) |
| [Custom Brand Icons](https://github.com/elax46/custom-brand-icons) | Emanuele | [MIT](licenses/MIT.txt) |
| [Hugeicons](https://hugeicons.com) | Halal Labs | [MIT](licenses/MIT.txt) |
| [Ionicons](https://github.com/ionic-team/ionicons) | Ionic | [MIT](licenses/MIT.txt) |
| [Lineicons](https://github.com/LineiconsHQ/Lineicons) | Lineicons | [MIT](licenses/MIT.txt) |
| [Meteor Icons](https://github.com/zkreations/icons) | zkreations | [MIT](licenses/MIT.txt) |
| [Phosphor Icons](https://github.com/phosphor-icons/core) | Phosphor Icons | [MIT](licenses/MIT.txt) |
| [Tabler Icons](https://github.com/tabler/tabler-icons) | Paweł Kuna | [MIT](licenses/MIT.txt) |
| [theSVG](https://github.com/glincker/thesvg) | thesvg.org | [MIT](licenses/MIT.txt) |

Logos and names of apps belong to their owners. This icon pack is not affiliated with any of them.

[releases]: https://github.com/TheElevatedOne/sundial-icon-pack/releases/latest
[issues]: https://github.com/TheElevatedOne/sundial-icon-pack/issues
[verification]: https://developer.android.com/developer-verification
[blueprint]: https://github.com/jahirfiquitiva/Blueprint
[cc-by-sa]: https://creativecommons.org/licenses/by-sa/4.0/
[cc-by]: https://creativecommons.org/licenses/by/4.0/
[cc-by-3]: https://creativecommons.org/licenses/by/3.0/
[cc0]: https://creativecommons.org/publicdomain/zero/1.0/
