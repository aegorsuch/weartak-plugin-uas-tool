# Third-party notices

The user confirmed full redistribution rights and GPL-3.0 for the WearTAK SDK
and UAS Tool icon assets below. The project's GPL-3.0-only license for original
code does not replace their own license terms.

## WearTAK Plugin SDK

| File | SHA-256 |
|---|---|
| `app/libs/weartak-plugin-sdk-debug.aar` | `11aa63b88ae57bbb7b6803233db652b0ea29296ca7e363f90c44230245a96437` |
| `app/libs/weartak-plugin-sdk-release.aar` | `409f2e556c0858247ca80601d7789c8c2450b40988527786daecf7cc46325d99` |

These AARs are built from public SDK source commit
[`cfbab369254a3b211d3dbf056b406578acb59932`](https://github.com/aegorsuch/weartak-plugin-sdk/tree/cfbab369254a3b211d3dbf056b406578acb59932),
tree `8b991b21ab40b01eaafbeb1fb380a8fe4fbd724c`, plus the transport v1 source
overlay pinned in `ci/plugin-sdk.json`. The overlay archive and full source
inventory are included in `ci/plugin-sdk-transport/`; their SHA-256 values are
verified by `ci/build_plugin_sdk.py`. The overlay source is also available at
[`weartak-wearos` commit `c59e67d3382fe158a5d75b2aa96bcf57cff8a766`](https://github.com/aegorsuch/weartak-wearos/tree/c59e67d3382fe158a5d75b2aa96bcf57cff8a766/ci/plugin-sdk-transport).
Rebuild both variants and run SDK unit tests with
`python ci/build_plugin_sdk.py`.

The exact GPL-3.0 license and SDK additional-permission notice are bundled at
`app/src/main/assets/licenses/weartak-plugin-sdk/`. The additional permission
is limited to the SDK material it identifies; it does not extend to the
transport overlay or other third-party components.

The previously bundled V2 AARs were independently reproduced from public SDK
commit [`fc272bd6d55483c5196f008dd6ccbe924ea0aa2f`](https://github.com/aegorsuch/weartak-plugin-sdk/tree/fc272bd6d55483c5196f008dd6ccbe924ea0aa2f),
tree `f45e3a98f06ea7629dcfcd75065b9390497a084e`. Both old AARs had the same
36 members as the source builds; all member contents matched after CRLF/LF
normalization, including byte-identical `classes.jar` files. Those historical
AARs are not the current SDK artifacts.

## UAS Tool icons

| File | SHA-256 |
|---|---|
| `app/src/main/res/mipmap-nodpi/uas_tool_app_icon.png` | `a4671fe5e655124a1ef216de17acdb943f3849a81e06825ba6fa47a31e3bdf6a` |
| `app/src/main/res/drawable/weartak_map_preview_altitude.png` | `ac43fb6038165ca5f575367a28e1843f143dd7185227c98ecf44cd4785fc7e4a` |
| `app/src/main/res/drawable/weartak_map_preview_flyto.png` | `de147abfed45bcbcea00de6def52993b40f1df96c86ab4a552e6fe5200f34bb2` |
| `app/src/main/res/drawable/weartak_map_preview_follow.png` | `923b011fd6ee54786bd896cf5c20fafc7d096d67bd364095448380d89ff7f147` |
| `app/src/main/res/drawable/weartak_map_preview_go.png` | `5e105b120c76949008ca4968b42eec887386c5339231db647c555bbc2a7734ca` |
| `app/src/main/res/drawable/weartak_map_preview_home.png` | `a379c9f6f45978c0d2edf378cf14598364f7bec1cfea321f9bb7cdc788a928e3` |
| `app/src/main/res/drawable/weartak_map_preview_pause.png` | `9acd71bb342a05ff6e6c429ea03f69eea0abbec713d6660501ce938a64fba395` |

The launcher icon matches the ATAK UAS Tool icon on its
[Google Play listing](https://play.google.com/store/apps/details?id=com.atakmap.android.uastool.plugin&hl=en).
The six map-control PNGs contain no license or attribution metadata. The user
identified the UAS Tool icons as GPL-3.0 and confirmed full redistribution
rights.

## Gradle Wrapper

The Gradle wrapper scripts retain their Apache License 2.0 notices. See
<https://www.apache.org/licenses/LICENSE-2.0>.
