# Testguide – Navigation Buddy

En kort guide för att installera appen och testa den på riktiga turer.

## 1. Installera

1. Öppna sidan **Releases** på GitHub på telefonen: <https://github.com/behedwin/navigation-buddy/releases>.
2. Ladda ner den senaste filen som heter `navigation-buddy-<version>.apk`.
3. Öppna filen. Android frågar om webbläsaren får installera appar: tillåt det för den här gången.
4. När en ny version kommer: gör samma sak. Inställningar och nycklar finns kvar.

## 2. Första start

1. Tryck **Start**. Tillåt plats ("När appen används") och aviseringar.
2. Tryck på den gula raden **Batterioptimeringen kan stoppa långa turer** och välj **Tillåt**. Annars kan Android stänga av appen när skärmen är släckt.
3. Öppna kugghjulet → **AI-tjänst**. Klistra in din nyckel från console.anthropic.com, välj modell i listan (Haiku är billigast) och tryck **Testa anslutningen**. Utan nyckel nämns platser bara vid namn.
4. Valfritt: **Varningar** → klistra in en gratis nyckel från data.trafikverket.se för vägarbeten, olyckor, halka och färjor.
5. Språk: kugghjulet → **Appens språk** väljer svenska eller engelska oberoende av telefonen. Berättelserna följer med så länge **Berättarstil → Språk** står på Automatiskt.
6. Valfritt: dra ner snabbinställningarna, tryck på pennan och lägg till rutan **Navigation Buddy**. Då kan du starta och stoppa utan att öppna appen.

## 3. Under en tur

- Starta, lägg ifrån dig telefonen och kör som vanligt med valfri navigeringsapp.
- Hörlurs- och rattknappar: **paus/spela** pausar, **nästa** hoppar över, **föregående** upprepar.
- Under 10 km/h pausar berättelserna. Varningar spelas ändå.
- Planerad rutt: öppna eller dela en GPX-fil till appen. Den väljs automatiskt under **Resa**.

## 4. Vad du ska titta efter

Skriv gärna ner tid och plats ungefär när något känns fel:

- **För tätt eller för glest:** ändra under **Hur ofta**.
- **Fel sida eller fel avstånd:** sa den "till vänster" när platsen låg till höger?
- **Platser bakom dig:** berättade den om något som du redan passerat?
- **Fel fakta:** stämmer det som sägs med verkligheten?
- **Varningar:** kom de i tid? Kom samma varning flera gånger?
- **Tystnad:** blev det helt tyst länge trots att det finns saker längs vägen?
- **Stopp:** slutade appen av sig själv?
- **Batteri:** hur mycket gick åt under en timme?

## 5. Skicka en felsökningslogg

Kugghjulet → **Om appen och källor** → **Debug** → **Dela logg**, och skicka den till dig själv. Loggen innehåller inga nycklar och ingen exakt position.

## 6. Kostnad

Kugghjulet → **Kostnad** visar en uppskattning för månaden. Som standard stannar AI-berättelserna vid 1 USD per tur och 10 USD per månad. Därefter fortsätter appen med enkla platsnamn och telefonens röst.
