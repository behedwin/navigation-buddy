# Navigation Buddy

*Svenska nedan · [English below](#english)*

Navigation Buddy är en Android-app som fungerar som en reseguide i passagerarsätet. Medan du kör, åker MC eller cyklar läser den upp korta berättelser och fakta om platser längs vägen framför dig. Den varnar också för sådant du bör känna till, som vägarbeten, avstängningar, väder och färjor.

Appen fungerar bredvid valfri navigeringsapp (Google Maps, Kurviger, Calimoto …) eller helt utan navigering. Du ställer in den, trycker på Start och lägger undan telefonen.

> **Status:** under utveckling. Ingen färdig version ännu.

## Så fungerar det
- **Vad ligger framför?** Appen gissar vägen framför dig utifrån OpenStreetMap och din färdriktning. En kort sektor framåt täcker in sådant som ligger runt hörnet. Du kan också ladda in en GPX-rutt.
- **Innehåll:** Wikipedia, OpenStreetMap och Riksantikvarieämbetet för berättelser. Trafikverket, SMHI och OpenStreetMap för varningar och info. Varje kategori kan slås av och på och viktas.
- **Din egen AI:** du ansluter din egen AI-tjänst med egen nyckel (Anthropic Claude eller en OpenAI-kompatibel tjänst). Du kan sätta en kostnadsgräns.
- **Röst:** telefonens inbyggda röst som standard. Vill du ha en mer naturlig röst kan du välja Azure eller ElevenLabs med egen nyckel. Telefonens röst är alltid reserv.
- **Profiler:** spara olika uppsättningar av inställningar och växla mellan dem.

## Installera
Ladda ner APK-filen från [Releases](https://github.com/behedwin/navigation-buddy/releases) på telefonen och öppna den. Se [testguiden](docs/testguide.md) för första start.

## Integritet
- Ingen backend, inga konton, ingen telemetri. Allt körs på telefonen.
- Nycklar lagras krypterat på telefonen och lämnar den bara för att anropa respektive tjänst.
- Din position skickas till kartdata-, Wikipedia-, Trafikverket- och SMHI-tjänsterna för att hämta information om området. **AI-tjänsten får bara text om platserna, aldrig din position.**

## Bygga själv
Kräver JDK 17+ och Android SDK.
```
./gradlew assembleDebug
```

## Licens och källor
Koden är licensierad under [Apache-2.0](LICENSE). Data: © OpenStreetMap-bidragsgivare (ODbL), Wikipedia (CC BY-SA), Trafikverket, SMHI, Riksantikvarieämbetet.

---

<a name="english"></a>
## English

Navigation Buddy is an Android app that acts as a tour guide in the passenger seat. While you drive, ride or cycle, it reads out short stories and facts about places on the road ahead of you. It also warns you about things worth knowing, such as road works, closures, weather and ferries.

It runs next to any navigation app (Google Maps, Kurviger, Calimoto …) or without one. Set it up, press Start and put the phone away.

> **Status:** in development. No release yet.

### How it works
- **What lies ahead?** The app predicts the road ahead from OpenStreetMap and your heading, plus a short sector ahead that covers what is round the corner. You can also load a GPX route.
- **Content:** Wikipedia, OpenStreetMap and the Swedish National Heritage Board for stories. The Swedish Transport Administration (Trafikverket), SMHI and OpenStreetMap for alerts and info. Each category can be turned on or off and weighted.
- **Your own AI:** connect your own AI service with your own key (Anthropic Claude or any OpenAI-compatible service). You can set a cost limit.
- **Voice:** the phone's built-in voice by default. For a more natural voice, choose Azure or ElevenLabs with your own key. The phone's voice is always the fallback.
- **Profiles:** save different sets of settings and switch between them.

### Install
Download the APK from [Releases](https://github.com/behedwin/navigation-buddy/releases) on your phone and open it. Android asks you to allow installs from your browser once.

### Privacy
- No backend, no accounts, no telemetry. Everything runs on the phone.
- Keys are stored encrypted on the phone and leave it only to call the service they belong to.
- Your position is sent to the map data, Wikipedia, Trafikverket and SMHI services to fetch information about the area. **The AI service receives only text about places, never your position.**

### Build
Requires JDK 17+ and the Android SDK.
```
./gradlew assembleDebug
```

### Licence and data sources
Code licensed under [Apache-2.0](LICENSE). Data: © OpenStreetMap contributors (ODbL), Wikipedia (CC BY-SA), Trafikverket, SMHI, Swedish National Heritage Board.
