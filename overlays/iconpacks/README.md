# Pek ikon sistem (Circular, Filled, Rounded)

Sumber: AOSP `frameworks/base/packages/overlays/IconPack*Overlay` (cawangan `android11-release`,
commit 8551ec363dcd7c2d7c82c45e89db4922156766ab), lesen Apache-2.0 (pengepala lesen asal dikekalkan
dalam setiap fail).

Hanya ikon yang namanya wujud dalam LineageOS 24 (frameworks_base 43296e92, Settings 2944bd69,
Launcher3 d28fad2d) **dan** jenis drawable-nya sama (vector / animated-vector / layer-list ...)
disalin. Fail yang merujuk sumber persendirian `@*android:` dibuang. Ini mengelakkan overlay
menggantikan sumber dengan jenis berbeza (boleh menyebabkan SystemUI ranap).

Dibina oleh `overlays/gen.py` -> `my.cusrom.overlay.iconpack.<gaya>.<sasaran>`.

Saiz (width/height) diselaraskan dengan fail Lineage 24 bagi 8 ikon; ic_setting & ic_widget Launcher
(saiz @dimen) tidak disalin.
