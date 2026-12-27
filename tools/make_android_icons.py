"""Writes the Android vector drawables (24dp stroke icons) and the adaptive launcher icon."""
import os
import sys

RES = sys.argv[1]

# Stroke icons on a 24x24 grid (round caps/joins, tinted at runtime).
ICONS = {
    "ic_power": "M12,3 V11 M7.05,6.05 A7,7 0 1,0 16.95,6.05",
    "ic_snow": "M12,2.5 V21.5 M3.8,7.25 L20.2,16.75 M3.8,16.75 L20.2,7.25 M9.5,4 L12,5.8 L14.5,4 M9.5,20 L12,18.2 L14.5,20 "
               "M4.4,10.5 L6.6,12 L4.4,13.5 M19.6,10.5 L17.4,12 L19.6,13.5",
    "ic_sun": "M16,12 A4,4 0 1,1 8,12 A4,4 0 1,1 16,12 Z M12,2 V4 M12,20 V22 M2,12 H4 M20,12 H22 "
              "M4.9,4.9 L6.3,6.3 M17.7,17.7 L19.1,19.1 M4.9,19.1 L6.3,17.7 M17.7,6.3 L19.1,4.9",
    "ic_drop": "M12,3 C12,3 6,10 6,14 A6,6 0 0,0 18,14 C18,10 12,3 12,3 Z",
    "ic_wind": "M3,9 H14 A3,3 0 1,0 11,6 M3,15 H17 A3,3 0 1,1 14,18 M3,12 H9",
    "ic_auto": "M20,12 A8,8 0 1,1 17.7,6.3 M18.2,2.5 V6.5 H14.2",
    "ic_bolt": "M13,2.5 L5,13.5 H11.5 L10.5,21.5 L19,10.5 H12.5 Z",
    "ic_quiet": "M4,9.5 H7.5 L12,5.5 V18.5 L7.5,14.5 H4 Z M16,9.5 L21,14.5 M21,9.5 L16,14.5",
    "ic_moon": "M20,14.5 A8,8 0 1,1 9.5,4 A6.5,6.5 0 0,0 20,14.5 Z",
    "ic_swing": "M8,4 V20 M4.5,7.5 L8,4 L11.5,7.5 M16,20 V4 M12.5,16.5 L16,20 L19.5,16.5",
    "ic_bulb": "M9,18 H15 M10,21 H14 M12,3 A6,6 0 0,0 8.5,13.9 C9.2,14.5 9.5,15.2 9.5,16 V17 H14.5 V16 "
               "C14.5,15.2 14.8,14.5 15.5,13.9 A6,6 0 0,0 12,3 Z",
    "ic_heart": "M12,20 C12,20 3.5,14.5 3.5,8.8 A4.3,4.3 0 0,1 12,7 A4.3,4.3 0 0,1 20.5,8.8 C20.5,14.5 12,20 12,20 Z",
    "ic_xfan": "M20,12 A8,8 0 1,1 12,4 M12,1 L15,4 L12,7",
    "ic_leaf": "M5,19 C5,10 11,5 20,4 C19,13 14,19 5,19 Z M5,19 L13,11",
    "ic_plus": "M12,5 V19 M5,12 H19",
    "ic_minus": "M5,12 H19",
    "ic_delete": "M4,7 H20 M9,7 V4.5 H15 V7 M6.5,7 L7.5,20 H16.5 L17.5,7",
    "ic_tile": "M3.5,5 H20.5 A2,2 0 0,1 22.5,7 V11.5 A2,2 0 0,1 20.5,13.5 H3.5 A2,2 0 0,1 1.5,11.5 V7 A2,2 0 0,1 3.5,5 Z "
               "M6,10.5 H18 M7,16.5 C8.2,17.6 5.8,19.2 7,20.5 M12,16.5 C13.2,17.6 10.8,19.2 12,20.5 "
               "M17,16.5 C18.2,17.6 15.8,19.2 17,20.5",
}

VECTOR = """<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="{d}" android:strokeColor="#FFFFFFFF" android:strokeWidth="{w}"
        android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
</vector>
"""

drawable = os.path.join(RES, "drawable")
os.makedirs(drawable, exist_ok=True)
for name, d in ICONS.items():
    with open(os.path.join(drawable, name + ".xml"), "w", encoding="utf-8") as f:
        f.write(VECTOR.format(d=d, w="1.6" if name == "ic_tile" else "1.8"))

# Adaptive launcher icon: blue gradient + white AC unit inside the 66dp safe zone.
FOREGROUND = """<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:scaleX="2" android:scaleY="2" android:translateX="30" android:translateY="30">
        <path android:pathData="{d}" android:strokeColor="#FFFFFFFF" android:strokeWidth="1.9"
            android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000" />
    </group>
</vector>
""".format(d=ICONS["ic_tile"])

BACKGROUND = """<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:pathData="M0,0 H108 V108 H0 Z">
        <aapt:attr name="android:fillColor">
            <gradient android:type="linear" android:startX="54" android:startY="0" android:endX="54" android:endY="108"
                android:startColor="#FF5CBEFF" android:endColor="#FF1868E2" />
        </aapt:attr>
    </path>
</vector>
"""

ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_bg" />
    <foreground android:drawable="@drawable/ic_launcher_fg" />
    <monochrome android:drawable="@drawable/ic_launcher_fg" />
</adaptive-icon>
"""

with open(os.path.join(drawable, "ic_launcher_fg.xml"), "w", encoding="utf-8") as f:
    f.write(FOREGROUND)
with open(os.path.join(drawable, "ic_launcher_bg.xml"), "w", encoding="utf-8") as f:
    f.write(BACKGROUND)
mipmap = os.path.join(RES, "mipmap-anydpi")
os.makedirs(mipmap, exist_ok=True)
with open(os.path.join(mipmap, "ic_launcher.xml"), "w", encoding="utf-8") as f:
    f.write(ADAPTIVE)
print("ok", len(ICONS) + 2, "drawables")
