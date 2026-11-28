# AI-Aréna (Android APK) – v1.2.0

Az **AI-Aréna** Android-alkalmazásként. A program maga az `index.html`; az APK építésekor egy kis „híd" fájl (`src/bridge.js`) kerül mellé, ez oldja meg a telefonos különbségeket.
(Az `index.html` eredetileg a GitHub Pages-es webes változat fájlja volt; a fejlesztés **v1.14.0 óta csak itt**, az APK projektben folyik, a webes repót nem frissítjük mellé.)

## Mit tud az APK a webes változathoz képest
- **Natív hálózati hívás** (a Capacitor `CapacitorHttp`-je): nincs CORS-korlát, bármelyik AI hívható.
- **Mentés a Letöltések mappába**: a 💾 mentés a `Letöltések/AI-Arena/` mappába írja a txt-t (engedély nem kell). Az Android WebView a böngészős letöltést nem tudja, ezt oldja meg a híd.
- **Források / linkek** az alapértelmezett böngészőben nyílnak meg.
- **Vissza gomb**: felugró ablak bezárása → teljes képernyős nézetből vissza → az app a háttérbe megy (a beszélgetés megmarad).
- **■ Megszakítás**: a felület azonnal felszabadul (a már elküldött kérést az AI-szolgáltató ettől még végigszámolhatja és felszámolhatja).
- A fejlécben a verzió: `Web v1.15.0 · APK v1.2.0` – így látszik, melyik APK van telepítve.
- Saját ikon (két kard), a név: **AI-Aréna**.

## Fontos tudnivalók
- Az APK **külön app**, a beállításai (API-kulcsok, PIN, limit, egyenleg) **nem azonosak** a böngészős AI-Aréna beállításaival. Az első indításkor a ⚙ Beállításokban újra meg kell adni a kulcsokat.
- Frissítésnél (új APK a régi fölé) a beállítások megmaradnak, mert az aláírókulcs ugyanaz (`android-extra/debug.keystore`, azonos a többi appodéval). Eltávolításkor viszont elvesznek.
- **Diktálás (🎤)**: az Android WebView-ban nincs beépített beszédfelismerés, használd a billentyűzet mikrofon gombját. A felolvasás (🔊) a telefon saját hangját használja; ha nem szól, jelezd.
- A beszélgetés **v1.14.0 óta nem vész el**, ha az Android a háttérben leállítja az appot (lásd lent).

## Ami a v1.15.0-ban / APK v1.2.0-ban új – videó
- **🎬 gomb** az alsó gombsorban (a 📎 mellett): videó választása a telefonról. Kérdésenként egy videó, legfeljebb 1 GB. Az 5 percnél hosszabb videónál rákérdez (kiírja a becsült tokenszámot).
- **Gemini:** a videót magát kapja (képet és hangot is), a Gemini Files API-n keresztül. A feltöltés és a feldolgozás állapota (%) a „gondolkodik…" sorban látszik.
- **Meta:** a videót magát kapja (Meta Files API, 1 nap múlva magától törlődik a Meta szerveréről). Csak **MP4**-et fogad; mást nem küld el, és ezt jelzi.
- **GPT, Claude, Grok, Perplexity:** videót nem fogadnak, ezért a videó **hangjának gépi átiratát** kapják. Az átiratot az OpenAI `gpt-transcribe` modellje készíti (kb. $0,0045 / perc, egyszer számolva, az OpenAI-egyenlegből), kérdésenként **egyszer**, utána mind a négy ugyanazt a szöveget kapja. A képet nem látják, ezt a válasz alatt jelzi. Az átirathoz **OpenAI API-kulcs kell** (a GPT-ablaknak nem kell bekapcsolva lennie). A 24 MB fölötti videóból a hangsávot a telefon vágja ki (újrakódolás nélkül), és ~20 MB-os részekben küldi. Az átirat a következő kérdéseknél is megmarad az előzményben. A Meta a nem-MP4 videó helyett szintén az átiratot kapja.
- **Az átirat mentése:** bekerül a havi gyűjtőfájlba (`VIDEÓ ÁTIRATA: …` rész), és külön fájlba is: `Letöltések/AI-Arena/Atirat_<videó neve>_<dátum_idő>.txt` (a videó neve, hossza, a kérdés és az átirat). Így később egy program egyenként is feldolgozhatja.
- Egy videó szolgáltatónként egyszer töltődik fel, akárhány ablak kéri. A követő kérdéseknél a videó már nem megy újra: az AI-k a saját korábbi válaszukból folytatják (részletes újrakérdezéshez csatold újra).
- **Gyerekzár:** a videós kérdés **olcsó modellnél is** beleszámít a napi limitbe (a videó drága). A beállításban: „Napi erős és videós kérdések száma".
- A ■ Leállít gomb azonnal felszabadítja az ablakot; a már elindult feltöltés a háttérben még befejeződhet.
- A videó csak az APK-ban csatolható (a böngészős változatban a gomb ezt jelzi).

## Ami a v1.14.0-ban / APK v1.1.0-ban új
- **A beszélgetés megmarad.** Minden kör után és az app háttérbe kerülésekor a beszélgetés a telefon helyi tárolójába kerül, induláskor visszatöltődik („🔄 A korábbi beszélgetés visszatöltve."). Eddig a WebView újraindulásakor elveszett. Az **Új beszélgetés** gomb a mentettet is törli.
- **Automatikus mentés gyűjtőfájlba.** Minden befejezett kör a `Letöltések/AI-Arena/Auto_Beszelgetesek_ÉÉÉÉ-HH.txt` fájl **végére** íródik (hónaponként új fájl): dátum, mód, a kérdés, az AI-k válaszai a forrásaikkal, végül az összefoglaló. Új beszélgetés kezdetén `ÚJ BESZÉLGETÉS` fejléc választja el. A félbehagyott (Leállít) kör is kimentődik, a hibaüzenetekkel együtt. A fájlt nem takarítja, nem törli — kézzel szerkeszthető. A kézi 💾 mentés (`Mentett_Beszelgetesek_…`) változatlan maradt.
- **Perplexity** a 6. AI-ként, magától bekerül egy ablakba (ha törlöd, nem jön vissza). Erős: `sonar-pro`, olcsó: `sonar`; minden modellje magától keres a weben, a forrásokat a válasz alatt mutatja. Kép és PDF küldését nem támogatja, ezt jelzi is. A „modellek listázása" nála nem működik (nincs ilyen végpontja), a modellnév kézzel megadható.
- **Gyerekzár:** a napi erős kérdések alapértéke 10 helyett **3** (frissítéskor egyszer 3-ra áll, utána a ⚙ Beállításokban szabadon átírható).

## Új repó létrehozása és az APK elkészítése (egyszer)
1. github.com → **+ → New repository** → név: `ai-arena-app`, **Public** → Create.
2. **uploading an existing file** → húzd be a Windows Intézőből ezeket **(a mappákat magukat, nem a bennük lévő fájlokat)**:
   `index.html`, `package.json`, `package-lock.json`, `capacitor.config.json`, `README.md`, `scripts` mappa, `src` mappa, `android-extra` mappa.
   Ellenőrizd a listát, majd **Commit changes**.
3. Hozd létre kézzel a munkafolyamat-fájlt: **Add file → Create new file**, a névmezőbe: `.github/workflows/build-apk.yml`, a szövegmezőbe másold be a `build-apk.yml` tartalmát, **Commit changes**.
   (Az ilyen ponttal kezdődő mappák húzással nem kerülnek fel.) Ez a commit elindítja az építést.
4. **Actions** fül → a legfelső futás: sárga pörgő pont = épül (3-5 perc), zöld pipa = kész, piros X = hiba.
5. Letöltés a telefon böngészőjével: `github.com/simita73-coder/ai-arena-app/releases/latest/download/ai-arena.apk`
6. Telepítés, majd ⚙ Beállítások → API-kulcsok megadása.

Piros X esetén: kattints a futásra → bal oldalt `build` → a piros X-szel jelölt lépés → a vörös hibaüzenetről képernyőkép.

## Frissítés később
- **Új programverzió (index.html):** töltsd fel a módosított `index.html`-t az `ai-arena-app` repóba, az APK magától újraépül. (A `ai-arena` Pages-repót már nem frissítjük.)
- **Csak az APK változik (híd, Java, ikon):** emeld a `package.json` `version` számát (a fejlécben ez látszik), és töltsd fel a módosított fájlokat.

## Fájlok
- `index.html` – maga a program (felület, AI-hívások, mentés, beszélgetés-megőrzés)
- `src/bridge.js` – a telefonos híd (mentés, linkek, Vissza gomb, megszakítás, verziószám)
- `scripts/build.js` – összeállítja a `www` mappát (index.html + híd)
- `scripts/patch_android.py` – a generált Android-projekt kiegészítése (plugin, ikon, aláírás)
- `android-extra/ArenaPlugin.java` – natív rész: txt mentése és **hozzáfűzése** a Letöltésekbe, webcím megnyitása, **videó választása és feltöltése** (Gemini, Meta), a hangsáv kivágása és az **átirat** (GPT)
- `android-extra/MainActivity.java` – a plugin regisztrálása
- `android-extra/res/` – az app ikonja (két kard)
- `android-extra/debug.keystore` – állandó debug aláírókulcs
- `build-apk.yml` – a GitHub Actions munkafolyamat (a repóban: `.github/workflows/build-apk.yml`)
