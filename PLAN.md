# PLAN v2 – Navigation Buddy

Android-app som fungerar som en reseguide i passagerarsätet. Den läser upp AI-genererade berättelser och fakta om platser längs vägen framför dig, och varnar för sådant du bör känna till, till exempel vägarbeten, avstängningar, väder och färjor. Appen körs bredvid valfri navigeringsapp (Google Maps, Kurviger, Calimoto) eller helt utan navigering. Den är **inte** kopplad till någon navigeringsapp.

Du ställer in appen, startar den och lägger undan telefonen. Den är till för att **lyssna** på, inte för att titta på eller prata med under färd. Färdsättet spelar ingen roll: bil, MC och cykel fungerar likadant.

> **Instruktion till Claude Code:** Läs hela planen och `CLAUDE.md`. Bygg alla faser i ett svep, i den ordning som står i avsnitt 7, utan att vänta på godkännande mellan faserna. För varje fas: arbeta på en egen branch (`phase-N-<namn>`), committa per logiskt steg, kör alla tester och kontrollera fasens "Klart när"-kriterier. Öppna sedan en PR och merga till `main`. Stanna och fråga ägaren **bara** när du behöver något som bara ägaren kan ge: nycklar, koppling till telefonen, konton, eller ett val som planen inte avgör. Ägaren läser inte koden. Förklara därför framsteg och frågor på enkel svenska.

---

## 1. Fastställda beslut

| Område | Beslut |
|---|---|
| Namn | **Navigation Buddy**. Paketnamn `io.github.behedwin.navigationbuddy`. |
| Kod | Publikt repo `github.com/behedwin/navigation-buddy`, licens **Apache-2.0**. |
| Målgrupp v1 | Ägaren (Pixel 9 Pro, Android 17). Ska gå att använda för andra som laddar ner APK:n och matar in egna nycklar. Ingen Play-publicering i v1. |
| Plattform | Nativ Android, Kotlin, Jetpack Compose, Material 3. minSdk 29, targetSdk senaste stabila. |
| Android Auto | Används inte. Appen ska fungera helt utan. |
| Språk i UI | Svenska och engelska. Följer telefonens språk. |
| Uppläsningsspråk | Svenska som standard. Inställbart (sv/en). |
| Geografi v1 | Sverige. |
| Aktivering | Manuell: Start-knapp i appen och Quick Settings-ruta. |
| Lookahead | **Kombinerat**: Väg framåt + Sektor framåt. GPX är ett valfritt alternativ. Se 4.1. |
| LLM | Användarens egen nyckel. Adaptrar: Anthropic (Claude) och OpenAI-kompatibel. Modellen väljs i inställningarna. Kostnadsgräns finns. |
| Röst | Molnröst (AI-röst) med en egen valfri nyckel. Telefonens inbyggda röst (Android TTS) används som reserv. |
| Backend | **Ingen.** Allt körs på telefonen. |
| Lagring | Room + DataStore. Nycklar i Android Keystore (krypterat). |
| Telemetri | Ingen. Inga positioner, rutter eller nycklar i loggar eller commits. |
| UI-stil | Enkelt, avskalat, modernt mörkt tema. Varje inställning har en kort förklaring och en infosymbol (ⓘ) som öppnar en längre förklaring. |

## 2. Utanför scope v1

- Ruttplanering och sväng-för-sväng-navigering i appen
- Offlinekartor och offline-LLM
- Konton, backend, delad cache
- Play-publicering
- Röststyrning eller frågor till guiden under färd
- Smart hantering av upprepning på sträckor man kör ofta. Enkel regel i v1: en plats läses inte upp igen inom X dagar (inställbart).
- Läsa navigeringsappens notiser för att gissa nästa sväng (möjligt experiment efter v1)

---

## 3. Arkitektur

```
LocationSource ──► LookaheadEngine ──► Corridor ──┬─► PoiAggregator ──► Ranker ──► NarrationGenerator (LLM)
 (Fused | GpxSim)   (Road + Sector | Gpx)         │   (Wiki sv/en, OSM, RAÄ)                     │
                                                  └─► AlertAggregator ──► AlertComposer (mall | LLM)
                                                      (Trafikverket, SMHI, OSM)                   │
                                                                                                  ▼
                                  AudioPlayer ◄── SpeechSynthesizer ◄── NarrationScheduler (prioritet, avbrott, täthet)
                                  (AudioFocus,     (Moln-TTS | Android TTS)
                                   MediaSession)
```

### 3.1 Paket

| Paket | Ansvar |
|---|---|
| `location` | `LocationSource`: `FusedLocationSource` (riktig GPS) och `GpxSimLocationSource` (spelar upp en GPX-fil med hastighetsfaktor 1–20× och paus). |
| `service` | `RideService`: foreground service (typ `location` + `mediaPlayback`) som äger hela flödet. Notis med Paus, Hoppa över och Upprepa. |
| `lookahead` | `LookaheadEngine` producerar en `Corridor`. Delar: `RoadAheadProvider`, `SectorProvider`, `GpxRouteProvider`. |
| `osm` | Overpass-klient, vägnätsbrickor, graf, matchning mot vägen (map-matching). |
| `poi` | `PoiSource` per källa, `PoiAggregator` (tar bort dubbletter), `PoiRanker`. |
| `alerts` | `AlertSource` per källa (Trafikverket, SMHI, OSM), `AlertAggregator`, `AlertComposer`. |
| `llm` | `LlmClient`: `AnthropicClient` och `OpenAiCompatibleClient`. Kostnadsräknare. |
| `narration` | `NarrationGenerator` (prompt, stil, cache), `NarrationScheduler`. |
| `speech` | `SpeechSynthesizer`: molnadapter(er) och `AndroidTtsSynthesizer`. Ljudcache. |
| `audio` | Uppspelning, AudioFocus (`GAIN_TRANSIENT_MAY_DUCK`), MediaSession (medieknappar). |
| `settings` | DataStore, profiler, export/import, säker nyckellagring. |
| `ui` | Compose: Hem, Inställningar, Profiler, Om/källor, Debug (dold). |
| `tile` | Quick Settings-ruta (start/stopp). |
| `net` | Gemensamt HTTP-lager: User-Agent, timeouts, felhantering, backoff. |

### 3.2 Tekniska val

| Område | Val |
|---|---|
| HTTP | OkHttp + kotlinx.serialization |
| DI | Manuell DI (en `AppContainer`). Ändrat från Hilt: färre byggverktyg och snabbare byggen. |
| Asynkront | Coroutines + Flow |
| Plats | FusedLocationProvider, ~1 Hz under färd |
| Anthropic | Officiella Java-SDK:n (`com.anthropic`) om den fungerar på Android. Annars rå HTTP mot Messages API. Verifieras i fas 4. |
| Debugkarta | Egen vektorvy (Compose Canvas) som ritar vägnätet från OSM-cachen, korridoren och kandidaterna. Ändrat från MapLibre: inga kartbilder från tredje part, inga villkor att uppfylla och ingen tung kartmotor i APK:n. |
| Tester | JUnit, MockWebServer för alla HTTP-klienter, ren Kotlin för geometri, Compose UI-tester för kärnflöden. |
| CI | GitHub Actions: bygg, lint och enhetstester vid varje PR. |
| User-Agent | `NavigationBuddy/<version> (+https://github.com/behedwin/navigation-buddy)` |

---

## 4. Kärnlogik

### 4.1 Lookahead: vad ligger framför?

Appen känner bara till position, fart och riktning. Den vet inte vart användaren ska, så den gissar.

| Del | Logik |
|---|---|
| **Väg framåt** | Hämta OSM-vägar i brickor runt positionen och bygg en graf. Matcha positionen mot närmaste vägsegment som har ungefär samma riktning (±45°). Följ vägen framåt. I korsningar: välj samma `ref`/`name`, annars minst vinkeländring. Längd 3–8 km (standard 5). |
| **Sektor framåt** | En kon i färdriktningen: ±30°, djup 5 km. |
| **Kombinerat (standard)** | Korridor = vägen framåt (buffert 500 m) **plus** en kort sektor nära (±45°, 1,5 km) som fångar sådant runt hörnet om man svänger. När ingen säker vägmatchning finns (terräng, färja, data saknas) används enbart Sektor. Träffar längs den gissade vägen prioriteras före träffar som bara finns i sektorn. |
| **GPX (valfritt)** | Om en GPX-rutt är vald och man följer den används den i stället för Väg framåt. Avvikelse > 300 m i > 30 s ⇒ tillbaka till Kombinerat. Projektionen går bara framåt, så att rutter som korsar sig själva fungerar. |

- Riktningen beräknas glidande från de senaste positionerna. `Location.bearing` används inte ensamt, eftersom det är brusigt i låg fart.
- **Paus under X km/h** (inställbart, standard 10 km/h i mer än 20 s): lookahead fryses och inga nya uppläsningar startar. Pågående uppläsning får tala klart.
- En felgissning kostar bara förgenererad text. Uppläsning sker endast när platsen faktiskt är nära.

### 4.2 Innehållskategorier

Varje kategori kan slås av eller på och har en **vikt** (Låg / Normal / Hög) som styr rankningen. Varningskategorier har dessutom ett eget **förvarningsavstånd**.

| Kategori | Typ | Källa | Anteckning |
|---|---|---|---|
| Historia och kulturarv | Berättelse | Wikipedia sv/en, OSM `historic=*`, RAÄ K-samsök | K-samsök verifierad i fas 3: ingen nyckel, sökning på område mot Kulturmiljöregistret (`kmr_lamningar`). Bara berättarvärda typer tas med (gravfält, runstenar, fornborgar, platser med tradition m.m.); kolmilor, fyndplatser och liknande hoppas över. |
| Kyrkor och museer | Berättelse | Wikipedia, OSM | |
| Natur och utsikter | Berättelse | Wikipedia, OSM `natural=*`, `tourism=viewpoint` | |
| Orter och bygder | Berättelse | Wikipedia | Läses upp när man kör in i en ny ort eller kommun. Fyller ut tystnaden där det finns få sevärdheter. |
| Vägarbeten, olyckor, avstängningar | Varning | Trafikverkets öppna API | Nyckel krävs. Situation 1.6 och RoadCondition 1.2 (namnrymd road.trafficinfo), FerryRoute/FerryAnnouncement 1.2 (namnrymd ferry.trafficinfo), licens CC0. Vägarbeten utan påverkan hoppas över. Verifierat mot riktiga data i fas 8. |
| Väglag och halka | Varning | Trafikverkets öppna API | |
| Färjor | Varning/info | Trafikverkets öppna API | Avgångar för Trafikverkets färjeleder. |
| Väder framåt | Varning/info | SMHI öppna data | Ingen nyckel. Prognos `snow1g` (ersatte pmp3g 2026) en bit framåt jämfört med vädret där du är, plus SMHI:s vädervarningar (IBWW). Varningar läses oförändrade med SMHI som källa, enligt SMHI:s villkor. |
| Bränsle och laddning | Info | OSM `amenity=fuel`, `amenity=charging_station` | Läge och öppettider, inga priser. |
| Trafikljus | Info | OSM `highway=traffic_signals` | Bara var trafikljusen står, inte om det är rött eller grönt. **Av som standard.** |
| Fartkameror | Info | OSM `highway=speed_camera` | Ofullständig data. Av som standard. |
| Viltolyckor | Varning | OSM viltvarningar (`hazard=animal_crossing/moose/deer`, skylt `SE:A19`) och Trafikverkets "djur på vägen" | Undersökt i fas 6: det finns ingen öppen källa med olycksplatser (viltolycka.se har bara statistik per kommun). OSM har bara några hundra viltvarningar i Sverige, så det är ett tillägg. Av som standard. |

**Dubbletter:** primärnyckel är Wikidata-ID. Annars räknas samma normaliserade namn inom 200 m som samma plats. Inom samma kategori räcker det att alla ord i det kortare namnet finns i det längre i grundform ("Gammelgården" = "Rättviks gammelgård").

**Cache (ändrat):** kartbrickor, Wikipedia- och RAÄ-svar sparas som gzip-filer per bricka (30 dagar). Room används för berättelser och uppläst historik från fas 4.

**Uppmätt täthet (fas 3):** Rättvik–Mora (38 km) ger 18 platser, cirka 5 per mil, utan dubbletter. Wikipedia och RAÄ svarar ibland "upptagen" och Overpass ger ofta 502/504; alla källor försöker igen med backoff.

**Ranking:** kategorivikt × (har text, textlängd, typvikt) − avstånd från korridorens mittlinje − (samma typ nyligen) − (träff bara i sektorn). Platser som redan lästs upp inom X dagar utesluts.

### 4.3 Berättelser (LLM)

- Genereras i förväg, när en plats hamnar i korridoren.
- **Berättarstil** (inställning):
  - **Berättelse:** 60–100 ord.
  - **Kort fakta:** en mening, t.ex. "Till vänster om en kilometer: avtagsväg mot Dalarnas museum."
  - **Blandat:** berättelse för hög rankning, kort fakta för övriga.
- **Ton** (inställning): Saklig / Lättsam / Med humor.
- **Intressen** (inställning): flerval, viktar innehållet i prompten.
- **Faktanivå** (inställning):
  - **Strikt (standard):** endast fakta ur bifogad källtext. Inga påhittade årtal, namn eller händelser.
  - **Med sammanhang:** strikt för årtal, namn och händelser, men allmänt sammanhang om landskap och bygd tillåts.
- Alltid: talspråk, inga listor eller markdown, inga uppmaningar att stanna eller titta bort från vägen. Engelsk källa översätts.
- **Riktning och avstånd** ("till vänster", "om en kilometer") räknas ut av appen och läggs först i texten. LLM:en gissar aldrig riktningen.
- Systemprompten versioneras i koden. Cache i Room med nyckeln `(poiKey, promptVersion, modelId, stil, ton, språk)`.
- Timeout 20 s, ingen retry-loop.

### 4.4 Varningar och info

- **Formulering** (inställning): **Fast mall** (standard: snabb, gratis och kan inte bli fel i fakta) eller **AI-formulerad**. Vid fel eller tom kostnadspott används alltid mallen.
- **Får avbryta berättelse** (inställning, standard Ja): berättelsen tonas ned, varningen spelas upp, och berättelsen återupptas från den avbrutna meningen om platsen fortfarande är aktuell. Annars kastas den. Ändrat 2026-12-06 efter ägarens test: bara viktiga varningar (fartkamera och viktigare) avbryter. Mindre varningar (trafikljus, tankställen, laddning, färjor, viltområden, väder) väntar tills berättelsen är klar, om inte inställningen **Även mindre varningar** är på. En berättelse som avbröts för högst två minuter sedan läses klart även om man har svängt bort från platsen.
- **Förvarningsavstånd** per kategori (inställning). Standard: avstängning/olycka 10 km, vägarbete 3 km, färja 15 km, väder 20 km, bränsle 5 km, trafikljus 300 m.
- Varningar gäller bara sådant som ligger i korridoren eller längs den gissade vägen. Längre bort än korridoren (5 km) räknas en varning om den ligger på samma vägnummer rakt fram, eller på GPX-rutten.
- Saker som kommer i klump (trafikljus i en korsning, mackar i en ort) läses en gång per sträcka.
- Varningar spelas även när guiden är pausad för låg fart, men inte när användaren själv har pausat.
- Samma varning läses inte upp igen under samma tur, om den inte har ändrats.

### 4.5 Schemaläggning och uppspelning

| Regel | Standard |
|---|---|
| Trigger för berättelse | Platsens närmaste punkt längs korridoren ≤ 800 m (större för utsikter och berg) |
| Minsta tid mellan berättelser | 3 min |
| Max berättelser per timme | 10 |
| Passerad innan uppspelning | Kastas |
| Kö | Varningar före berättelser. Högst en väntande berättelse. |
| Täthet (förval) | Lugn / Normal / Pratig ändrar värdena ovan |

- AudioFocus `GAIN_TRANSIENT_MAY_DUCK`: navigeringsappens röst och musik sänks medan appen pratar. Nekas fokus: försök igen inom triggerfönstret, annars kasta.
- **Medieknappar** via MediaSession: Spela/Paus = pausa/återuppta guiden, Nästa = hoppa över, Föregående = upprepa. Risk: en annan app (musik) kan ta knapparna. Testa och dokumentera.

### 4.6 Röst

- `SpeechSynthesizer`-interface med molnadapter(er) och `AndroidTtsSynthesizer` som reserv.
- **Val av molntjänst i fas 5:** jämför OpenAI TTS, ElevenLabs, Google Cloud TTS och Azure Speech på svensk röstkvalitet, pris, villkor och latens. Implementera den bästa och, om det är billigt att lägga till, en till. Redovisa jämförelsen för ägaren.
- **Resultat fas 5 (2026-12-06):** Azure AI Speech är förstaval: inbyggda svenska neurala röster (Sofie, Mattias, Hillevi), 15 USD per miljon tecken, 0,5 miljoner tecken gratis per månad, enkel nyckel plus region. Appen måste tala om att rösten är AI-genererad (läggs i Om-sidan i fas 7). ElevenLabs finns som andraval: uttrycksfulla flerspråkiga röster, 40–80 USD per miljon tecken, kräver ett röst-id. OpenAI TTS är bortvald eftersom tjänsten stängs 2027-01-06. Google är bortvald eftersom den kräver ett tjänstekonto i stället för en enkel nyckel. **Ägarens beslut:** telefonens inbyggda röst är standard. Azure (eller ElevenLabs) är ett frivilligt val i inställningarna för den som har en egen nyckel. Telefonens röst används alltid som reserv.
- Ljudet genereras direkt efter texten (i förväg) och cachas som fil.
- Android TTS används när ingen molnnyckel finns, nätet saknas, molntjänsten ger fel eller kostnadsgränsen nåtts.
- Inställningar: tjänst, nyckel, röst, talhastighet. Knapp: **Provlyssna**.

### 4.7 Kostnad och modell

- Modellval: hämta modellistan från leverantören (Anthropic Models API, `/v1/models` för OpenAI-kompatibla) eller fritt fält. Standard för Anthropic: `claude-opus-5-5`. Billigare val som Claude Haiku 5.5 visas med uppskattad kostnad.
- Kostnadsräknare per tur och per månad, för LLM och moln-TTS. Den bygger på tokens/tecken från svaren och en pristabell som användaren kan justera. **Det är en uppskattning, inte fakturan.**
- **Kostnadsgräns** (inställning) per tur och per månad. När gränsen nås: byt till kort fakta med mallar och telefonens röst, och meddela det en gång med ljud.
- Tak för antal LLM-anrop per timme (standard 30).

### 4.8 Inställningar och profiler

Alla inställningar ovan samlas i grupperna **Innehåll**, **Varningar**, **Berättarstil**, **Röst**, **AI-tjänst**, **Kostnad**, **Färd** (lookahead, paus under X km/h, GPX) och **Täthet**.

- **Profiler:** spara, byt namn, duplicera och växla mellan uppsättningar av inställningar, t.ex. "Söndagstur" och "Pendling". Aktiv profil visas på Hem-skärmen.
- **Export/import** av profiler som JSON-fil. **Nycklar följer aldrig med.**
- Ändringar slår igenom direkt, även under pågående tur.
- **Testa anslutning** för både AI och röst: genererar och läser upp en provberättelse och visar svarstid.

---

## 5. UI och design

**Principer:** avskalat och lugnt. En sak per skärm. Stora tryckytor. Kort text med ⓘ för mer. Inget som kräver uppmärksamhet under färd.

**Färger (mörkt tema):**

| Roll | Färg |
|---|---|
| Bakgrund | `#0E1116` |
| Yta (kort) | `#161B22` |
| Yta, upphöjd | `#1E2530` |
| Kantlinje | `#2A313C` |
| Text, primär | `#E6E8EB` |
| Text, sekundär | `#9AA4B2` |
| Accent (primär, Start, valda saker) | `#4FD1C5` (dämpad turkos) |
| Varning | `#F5B544` (bärnsten, endast varningar) |
| Fel/Stopp | `#FF6B6B` |

**Typografi:** systemtypsnitt, tydlig hierarki, minst 16 sp brödtext. Kontrast enligt WCAG AA.

**Skärmar:**
1. **Hem:** stor rund Start/Stopp-knapp, aktiv profil (tryck för att byta), status i klartext ("Lyssnar längs E45 · nästa: Mora kyrka om 2 km"), varning om något saknas (t.ex. ingen AI-nyckel).
2. **Inställningar:** grupperade listor. Varje rad har titel, en rad förklaring och ⓘ som öppnar ett bottenark med längre förklaring på enkel svenska/engelska.
3. **Profiler:** lista, skapa, duplicera, exportera/importera.
4. **Om och källor:** källhänvisningar (OSM/ODbL, Wikipedia/CC BY-SA, Trafikverket, SMHI, RAÄ) och licens.
5. **Debug** (dold, öppnas via Om-skärmen): karta med position, korridor och kandidater, pipelinestatus, GPX-simulering, loggexport.

**Appikon:** enkel och geometrisk. En stiliserad väg som övergår i en ljudvåg/pratbubbla, i accentfärg på mörk botten.

---

## 6. Integritet och säkerhet

- Nycklar lagras krypterat i Keystore. De visas maskerade och loggas aldrig.
- Vad som skickas vart:
  - Position och korridor går till Wikipedia, Overpass, Trafikverket och SMHI.
  - **Till LLM:en skickas källtext om platser, inte användarens position.**
  - Till TTS skickas bara den färdiga texten.
- Ingen telemetri. Debugloggen ligger bara lokalt och kan exporteras manuellt, utan nycklar. Koordinater avrundas i exporten.
- Repot är publikt: utvecklingsnycklar ligger i `secrets.properties` som står i `.gitignore`, och CI kontrollerar att inga nycklar har commitats.
- README beskriver ovanstående på svenska och engelska.

---

## 7. Faser

Varje fas byggs på en egen branch, testas, kontrolleras mot "Klart när", öppnas som PR och mergas. Faserna körs i följd utan godkännande emellan.

### Fas 0 – Projektsetup
- Installera Android Studio/SDK vid behov. Skapa GitHub-repot `behedwin/navigation-buddy` (publikt) med LICENSE (Apache-2.0), README (sv/en), `.gitignore` och `CLAUDE.md`.
- Android-projekt, Gradle med versionskatalog, lint, enhetstester och GitHub Actions CI.
- Tema och designsystem enligt avsnitt 5, strängresurser sv/en och en tom Hem-skärm.
- **Klart när:** appen bygger lokalt och i CI, startar i emulatorn och `./gradlew test` är grönt.

### Fas 1 – Platsmotor och simulering
- `LocationSource`, Fused och GpxSim. `RideService` som foreground service med notis. Behörighetsflöde (fin plats, notiser). Kontrollera att bakgrundsplats inte behövs när tjänsten startas från UI eller ruta, med Android 17:s regler.
- Debugskärm: position, kurs, fart och källa.
- **Klart när:** en GPX spelas upp i simulering med skärmen släckt i emulatorn och tjänsten lever vidare.

### Fas 2 – Lookahead
- `SectorProvider`, `RoadAheadProvider` (Overpass, brickcache som gzip-filer, graf, map-matching), `GpxRouteProvider` och kombinationslogiken i 4.1. Paus under X km/h.
- Debugkarta med position och korridor.
- Enhetstester: geometri, korsningsval, GPX-parsning inklusive självkorsande rutt, växling mellan väg och sektor.
- **Klart när:** en simulerad tur ger rimlig korridor, och Väg framåt följer rätt väg genom minst 5 testkorsningar.

### Fas 3 – Platskällor (POI)
- Wikipedia sv/en, OSM och RAÄ (efter verifiering). Aggregator, dubblettkontroll, ranker med kategorivikter, cache.
- Debugkartan visar kandidater per källa och poäng.
- **Klart när:** en känd teststräcka listar förväntade sevärdheter utan dubbletter. Mät datatätheten på landsbygd och justera vikterna om den är för tunn.

### Fas 4 – AI-berättelser
- `AnthropicClient` och `OpenAiCompatibleClient`, säker nyckellagring, modellval, kostnadsräknare och kostnadsgräns, prompt med stil/ton/intressen/faktanivå, cache och anropstak.
- **Klart när:** Anthropic-adaptern fungerar mot riktig tjänst (om nyckel finns), och MockWebServer-tester täcker lyckat svar, timeout, 401, 429 och nådd kostnadsgräns. 10 slumpade berättelser i strikt läge innehåller inga fakta som saknas i källtexten (kontrolleras automatiskt med en andra LLM-granskning och stickprov).

### Fas 5 – Röst och uppspelning
- Jämför molnrösttjänster (4.6), implementera vald adapter och Android TTS som reserv, ljudcache, AudioFocus, MediaSession-knappar, scheduler med prioritet och avbrott, notisknappar.
- **Klart när:** en simulerad 30-minuterstur i emulatorn ger uppläsningar som respekterar mellanrum, tak och avbrott, och reserven tar över när molnnyckeln saknas.

### Fas 6 – Varningar och info
- Trafikverket (situationer, väglag, färjor), SMHI, OSM (bränsle, laddning, trafikljus, fartkameror). Undersök källa för viltolyckor. Mallar sv/en, AI-formulering, förvarningsavstånd per kategori.
- **Klart när:** MockWebServer-tester för varje källa. En simulerad tur med inspelade svar ger rätt varningar på rätt avstånd, och varningar avbryter berättelser enligt inställningen.

### Fas 7 – Inställningar, profiler och aktivering
- Inställningsskärmar enligt 4.8 med ⓘ-förklaringar, profiler, export/import, Quick Settings-ruta, GPX-import via filväljare och "Dela till", Om och källor.
- **Klart när:** alla inställningar påverkar flödet utan omstart, en tur kan startas från rutan utan att öppna appen, och export/import fungerar utan nycklar.
- **Resultat fas 7 (2026-12-06):** Åtta inställningsgrupper (Innehåll, Varningar, Berättarstil, Röst, AI-tjänst, Kostnad, Resa, Hur ofta) med ⓘ på varje val. Ändringar sparas direkt i den aktiva profilen och gäller även under en pågående tur. Testknappar för röst och AI visar svarstid. Profiler kan väljas, skapas, döpas om, kopieras, tas bort, återställas och exporteras/importeras som JSON-fil; nycklar ligger separat och följer aldrig med. GPX-filer importeras via filväljaren, "Öppna med" eller "Dela till" och stannar i telefonen. Snabbinställningsrutan startar turen via en osynlig aktivitet (Android kräver att appen syns när en platstjänst startas) och stoppar den direkt. Om-sidan listar datakällor och licenser, AI-upplysningarna och SMHI-villkoret.

### Fas 8 – Härdning och leverans
- Debuglogg med export, guide för undantag från batterioptimering, kontroll av minne och batteri i simulering, en signerad release-APK som GitHub Release.
- Installation på ägarens Pixel 9 Pro via trådlös felsökning.
- **Klart när:** hela kedjan fungerar i en lång simulerad tur, APK:n är publicerad och installerad, och ägaren har fått en kort testguide.
- **Resultat fas 8 (2026-12-06):** Release-bygget (krympt med R8) är provat i emulatorn: inga krascher, och AI-anropet fungerar. Minnet låg stabilt kring 170–185 MB under en simulerad tur. Batteriguiden finns under Resa och som påminnelse på startskärmen. Loggposter är en rad var, och felnamn är läsbara även i release. Trafikverket-frågorna behövde namnrymder och Situation 1.6; det är rättat och kontrollerat mot riktiga data. Signeringsnyckeln ligger i `%USERPROFILE%\.navigation-buddy\` utanför repot. Testguiden finns i `docs/testguide.md`.
- **Karta (ägarens val 2026-12-06):** En fällbar panel på startsidan visar en enkel ritad karta i appens stil. Den har färdriktningen uppåt och visar vägnätet, korridoren, konen, berättelser och varningar. Man zoomar med två fingrar. Ett tryck på en punkt öppnar ett kort med info, Läs upp nu, Hoppa över (för den här turen) och Läs mer (källan). Under Resa finns ett ritat exempel som ändras live när man drar i reglagen för framåtblick, avstånd och bredd.
- **Karta, ändrat (ägarens val 2026-12-06):** Kartan har alltid norr uppåt och snurrar inte. Man zoomar med två fingrar, dubbeltryck eller knapparna + och −, och drar för att titta runt. En knapp tar en tillbaka till sin position. Kartan visar position och vägar även när ingen tur är igång; då hämtar den positionen själv, mer sparsamt (var tredje sekund). Vägarna byggs en gång per OSM-ruta och ritas om med en enda transform, så att det inte laggar.
- **Karta, titta runt (ägarens val 2026-12-06, v0.8.0):** Man kan zooma ut till hela Sverige och dra kartan vart man vill. Utzoomat visas ortnamn, och längre ut en inbyggd översiktskarta med kust, gränser och stora sjöar. Vägar och översiktskarta visas aldrig samtidigt, eftersom kusten är för grov för att ligga under riktiga vägar: mellan cirka 30 och 45 km tonar vägarna bort och översiktskartan in (Natural Earth, fri att använda; byggs om med `tools/build_basemap.py`). Inzoomat ser kartan ut som förut. När man zoomar in (cirka 4 km från mitten till kanten) laddas vägarna för den yta som syns, närmast mitten först, när kartan har stått still en kort stund. Rutor man har dragit förbi slutar laddas, och rutor som misslyckas (upptagen server) försöks igen så länge de syns. Innan positionen är hittad visar kartan hela Sverige. Kartan har en egen, lättare vägcache i minnet så att tittandet aldrig trycker ut turens vägar, och de delar hämtning och diskcache så att samma ruta inte hämtas två gånger samtidigt.
- **Bara varningar (ägarens val 2026-12-06):** Berättelser kan stängas av under Inställningar → Innehåll (inte på startsidan; ägarens val). När de är av står det "Bara varningar" på startsidan.
- **Anslutningar (ägarens val 2026-12-06):** Ett menyval, Inställningar → Anslutningar, samlar Trafikverkets nyckel och AI-tjänsten (tjänst, nyckel, modell). Båda har en testknapp. Rösttjänsternas nycklar ligger kvar under Röst, eftersom de hör ihop med valet av röst.
- **Saknad nyckel (ägarens val 2026-12-06):** Reglage som kräver en nyckel visas avstängda och gråa, med texten "Kräver …", så att man ser vad som inte är i bruk. Utan Trafikverket-nyckel gäller det vägarbeten, olyckor, väglag och färjor. Utan AI-tjänst gäller det AI-formulerade varningar, berättarstil, ton och faktaläge. Den sparade inställningen ändras inte, så allt kommer tillbaka när nyckeln läggs in. När de är av slås inga platser upp och ingen AI används för berättelser; varningar om trafik, väg och väder fungerar som vanligt.
- **Telefonens röster (ägarens val 2026-12-06):** Under Röst kan man välja bland telefonens röster, en för svenska och en för engelska. Valen är Automatisk, rösterna i telefonen och rösterna via nätet. Varje val har en Lyssna-knapp, och det finns en knapp för att ladda ner fler röster. En nätröst som inte når fram ersätts automatiskt av samma röst i telefonen, annars av telefonens standardröst. Gratis och utan konto. En inbyggd AI-röst (Supertonic via sherpa-onnx) utreddes men byggs inte nu: den kräver en nedladdning på 129 MB, licensen har villkor och leverantören håller på att läggas ner.
- **Lägesrapport (ägarens val 2026-12-06):** Under Varningar finns en lägesrapport som är avstängd från början. När den är på säger appen med jämna mellanrum (5–60 minuter) det man valt av följande: hastighet, hastighetsgräns, väg, färdriktning, körd sträcka, körtid, snittfart och klockslag. Det är en "jag är kvar"-signal. Rapporten väntar tills det är tyst, avbryter aldrig, räknas inte som en berättelse och kommer inte när man står still eller har pausat. Hastighetsgränsen kommer från OSM-taggen `maxspeed`, och bara när den är ett rent tal. Det finns en Provlyssna-knapp.
- **Azure-röst, enklare (ägarens önskemål 2026-12-06):**
  - I fältet "Region eller adress" går det att klistra in vilken adress som helst till resursen, till exempel Project endpoint från AI Foundry. Appen använder då resursens egen adress, `https://<namn>.cognitiveservices.azure.com/tts/...`, så att man inte behöver kunna regionen.
  - Knappen "Testa och hämta röster" kontrollerar nyckeln mot röstlistan och gör ett kort prov. Svaret säger i klartext vad som fungerar och vad som är fel.
  - Rösterna som nyckeln ger tillgång till visas i två rullistor, svenska och engelska (GB och US). Varje lista har en Lyssna-knapp.
  - Överst under Röst står vilken röst som används just nu.
- **Ägarens önskemål (2026-12-06):** Claude-modellen väljs i en rullista (Haiku 5.5 billigast, Sonnet 5.5, Opus 5.5 standard, Fable 5.2 eller egen modell). Priserna fylls i automatiskt för kostnadsuppskattningen.

### Därefter – Fälttest (ägaren)
Ägaren testar på riktiga turer (landsväg, tätort, glesbygd). Därefter justeras standardvärden för täthet, triggeravstånd, korridorbredd och ranking.

---

## 8. Vad ägaren behöver bidra med

| När | Vad |
|---|---|
| Fas 0 | GitHub-inloggning för `gh` (en gång). |
| Fas 4 | Claude API-nyckel i `secrets.properties` (för test mot riktig tjänst). |
| Fas 5 | Godkänna val av rösttjänst och skapa konto/nyckel. |
| Fas 6 | Nyckel till Trafikverkets öppna API. |
| Fas 8 | Slå på utvecklaralternativ och trådlös felsökning på telefonen. |

Saknas en nyckel bygger Claude vidare med låtsasservrar och noterar vad som är otestat mot riktig tjänst.

---

## 9. Risker

| Risk | Hantering |
|---|---|
| Tunn data på svensk landsbygd | Mät i fas 3. Kategorin "Orter och bygder" fyller ut. Vikta upp OSM och RAÄ. |
| Fel gissning i korsningar | Kombinerat läge med sektor nära, kort fakta vid osäkerhet, uppläsning först när man är nära. |
| Overpass begränsningar/driftstopp | Brickcache, backoff, alternativ instans som inställning. |
| K-samsök eller viltdata oklara | Valfria källor. Hoppa över om de inte går att använda. |
| LLM-hallucinationer | Strikt läge som standard, grundning i källtext, automatisk granskning i fas 4. |
| Kostnad | Kostnadsgräns, cache, förgenerering bara inom korridoren, billigare modell som val. |
| Latens för moln-TTS | Ljudet genereras i förväg och cachas. Android TTS som reserv. |
| Medieknappar tas av annan app | Notisknappar finns alltid. Dokumentera beteendet. |
| Batterioptimering stänger tjänsten | Pixel är relativt snäll. Guide i appen för undantag. |
| Android 17-ändringar för foreground services | Verifiera i fas 1 mot aktuell dokumentation. |
| Distraktion | Endast ljud under färd, inga uppmaningar i texterna. |

## 10. Konventioner

- Inga nycklar, positioner eller rutter i loggar, commits eller issues.
- All extern HTTP går via `net`-lagret.
- Alla standardvärden samlas i `Defaults.kt`.
- UI-strängar i resursfiler (sv/en). Kod, kommentarer och commit-meddelanden på engelska.
- Varje källa och leverantör ligger bakom ett interface så att den kan bytas eller stängas av.
