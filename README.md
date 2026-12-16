# Duel Hub

A card duel table for Minecraft. Sit down across from a friend, or play against the AI, with the rules handled by the open-source EDOPro engine ([ygopro-core](https://github.com/edo9300/ygopro-core)).

[อ่านภาษาไทย](#ภาษาไทย)

**Unofficial fan project.** Not affiliated with, endorsed by or sponsored by Konami, Mojang or Microsoft. Yu-Gi-Oh! and its cards belong to their respective owners. The mod file contains no official card database and no official card pictures. It does contain the card scripts (code written by the EDOPro community).

## What it does

- Duel the AI, a friend in the same world, or two people on one computer
- A 3×2 duel table in the world: you see the other player in front of you, and others can walk up and watch
- Rooms anyone in the world can join, or private rooms with a 4-digit code
- Deck builder with filters, `.ydk` import and export, and a sample hand
- Card database, pack opening, duel history and replays
- English and Thai

## Requirements

| | |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.200 or newer (21.1.x) |
| System | **Windows 64-bit (x64) only** |

To duel a friend, both players need the mod, and so does the server. The duel runs on the server, or on the computer of whoever opened the world, so **that machine must be Windows too**. Most rented servers run Linux and will not work yet.

## Install

1. Install NeoForge for Minecraft 1.21.1.
2. Put `duelhub-<version>.jar` in the `mods` folder.
3. Start the game and press **Duel Hub** in the top left of the title screen, or type `/duelhub` in a world.
4. Press **Download card data** (about 9 MB, once).

## Play with a friend

1. Join the same world: a server with the mod, or a single-player world opened to LAN.
2. Craft a duel table (below) and place it.
3. Right-click the table and sit down. Choose private if you want a room code.
4. Your friend right-clicks the same table and sits opposite.

```
G G G     G = green wool
P   P     P = any planks
P   P
```

| Command | Opens |
|---|---|
| `/duelhub` | the main menu |
| `/duelhub online` | the rooms |
| `/duelhub table` | the nearest duel table, or the duel you are in |

## What it downloads

Everything is stored in the `duelhub` folder of your game folder.

| What | From | When |
|---|---|---|
| Card database, texts, ban lists | Project Ignis on GitHub | When you press Download or Update. Missing ban lists are also fetched when the data loads |
| Card pictures | YGOPRODeck | One by one when first shown, then kept on disk |
| Set lists for packs (about 25 MB) | YGOPRODeck | When you press the download button on the pack screen |
| Card number look-ups | YGOPRODeck | When an imported deck has cards the database does not know |

A dedicated server downloads the card data **by itself** when it starts. A world you host uses the data you downloaded from the menu; only if you have not, it downloads the first time another player opens a room or challenges someone there. Only data is downloaded, never anything that runs: the rules engine and the card scripts are inside the mod file. New cards therefore come with new versions of the mod. The mod has no accounts and no tracking. These sites see your IP address, as with any download.

## Build from source

Needs JDK 21.

```
./gradlew build
```

The jar is written to `build/libs`. The build downloads the card scripts from Project Ignis (a fixed version) and puts them in the jar. Tests that need card data use a folder where the mod has already downloaded it: `./gradlew build -Dduelhub.devData=<path to that duelhub folder>`.

The engine library is already in the repository. To build it yourself you need Visual Studio with C++:

```
git clone https://github.com/edo9300/ygopro-core native/ygopro-core
git -C native/ygopro-core checkout 1e3bcfd95560eea7bddd00ef79a13b247d9a6585
git -C native/ygopro-core submodule update --init
native\build-windows.bat
```

Then copy `native/out/windows-x64/ocgcore.dll` to `src/main/resources/natives/windows-x64/`.

## Use of AI

Most of this mod's code was written with an AI assistant (Claude).

## License

[AGPL-3.0-or-later](LICENSE). If you pass on the mod, changed or not, you must also offer its source code under the same license. Parts made by others are listed in [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt).

---

## ภาษาไทย

ม็อดโต๊ะดวลการ์ดสำหรับ Minecraft เล่นกับเพื่อนหรือ AI ได้ ระบบกติกาใช้เอนจินโอเพนซอร์สของ EDOPro

**เป็นผลงานแฟนเมด ไม่เกี่ยวข้องและไม่ได้รับการรับรองจาก Konami, Mojang หรือ Microsoft** ในไฟล์ม็อดไม่มีฐานข้อมูลการ์ดหรือรูปการ์ดของทางการ

### ต้องมี
- Minecraft 1.21.1 และ NeoForge 21.1.200 ขึ้นไป (21.1.x)
- **Windows 64-bit (x64) เท่านั้น**
- ถ้าเล่นกับเพื่อน ต้องลงม็อดทั้งสองคนและในเซิร์ฟเวอร์ด้วย เครื่องที่เปิดเซิร์ฟเวอร์หรือเปิดโลกก็ต้องเป็น Windows เซิร์ฟเวอร์เช่าส่วนใหญ่เป็น Linux จึงยังใช้ไม่ได้

### ติดตั้ง
1. ลง NeoForge สำหรับ Minecraft 1.21.1
2. เอาไฟล์ `duelhub-<version>.jar` ใส่โฟลเดอร์ `mods`
3. เปิดเกม กดปุ่ม **Duel Hub** มุมซ้ายบนของหน้าแรก หรือพิมพ์ `/duelhub` ในโลก
4. กดโหลดข้อมูลการ์ด (ประมาณ 9 MB ครั้งเดียว)

### เล่นกับเพื่อน
1. เข้าโลกเดียวกัน (เซิร์ฟเวอร์ที่มีม็อด หรือโลกที่เปิด LAN)
2. คราฟต์โต๊ะดวล: แถวบนขนแกะเขียว 3 ก้อน แถวกลางและล่างใส่ไม้กระดานที่ช่องซ้ายกับขวา แล้ววางโต๊ะ
3. คลิกขวาที่โต๊ะแล้วนั่ง ถ้าอยากเล่นส่วนตัวให้เลือกแบบมีรหัส
4. ให้เพื่อนคลิกขวาที่โต๊ะเดียวกันแล้วนั่งฝั่งตรงข้าม

ข้อมูลการ์ดโหลดจาก Project Ignis และรูปการ์ดโหลดจาก YGOPRODeck เซิร์ฟเวอร์จะโหลดข้อมูลการ์ดเองตอนเปิด ส่วนโลกที่เปิดเองจะใช้ข้อมูลที่คุณกดโหลดไว้ ถ้ายังไม่ได้โหลด จะโหลดเองตอนเพื่อนสร้างห้องหรือท้าดวลครั้งแรก

โค้ดส่วนใหญ่ของม็อดนี้เขียนโดยใช้ AI (Claude) ช่วย สัญญาอนุญาต [AGPL-3.0-or-later](LICENSE): ถ้านำม็อดไปแจกต่อ ต้องเปิดซอร์สโค้ดให้ด้วย
