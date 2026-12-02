# Moderní střecha AI 0.2 – vývojový prototyp

Nový samostatný zdrojový projekt Android (Java 17, Android 12+). Není to již sestavené APK a nejde o přímé připojení k osobnímu účtu ChatGPT. Původní ZIP nebyl dostupný. Aplikace ani Rokid nebyly fyzicky otestovány.

## 1. Sestavení na GitHubu

1. Rozbal ZIP a nahraj **obsah** do kořene privátního repozitáře ModerniStrechaAI. Zachovej strukturu složek `app/`, `server/`, `.github/workflows/` a soubory `settings.gradle`, `build.gradle`. GitHub web na mobilu nemusí umět nahrát složky nebo skryté soubory; zapni verzi webu pro počítač nebo použij počítač a Git. Nepřejmenovávej zdrojové soubory.
2. Pokud `.github/workflows/build.yml` chybí, vytvoř přes Add file → Create new file přesně tuto cestu a vlož obsah `build.yml` z archivu.
3. Actions → Sestavit APK → Run workflow (případně po nahrání souborů proběhne push automaticky).
4. Po úspěšném běhu otevři Artifacts → ModerniStrechaAI-0.2-APK. Stáhni a rozbal ZIP s APK. Jde o debug APK, ne produkční distribuci. Při instalaci Android může vyžadovat povolení instalace z tohoto zdroje.
5. Pokud sestavení selže, otevři log kroku s chybou. Nepovažuj APK za hotové, dokud build neprojde.

## 2. Funkce

- Hlas: české rozpoznávání přes Android a systémové předčítání. Zvuk v brýlích závisí na Bluetooth směrování telefonu, nejedná se o ověřený přímý mikrofon SDK ani ovládání bez telefonu.
- Deník: název zakázky, diktování, časové záznamy, místní soubory a sdílení textu. Nejde o certifikovaný stavební deník; data zálohuj, odinstalace smaže místní data.
- Fotografie: import z telefonu / Hi Rokid; lokální uložení pod zakázku, náhled a AI analýza přes server. Přímé pořízení v brýlích experimentální.
- Kalendář: čtení dnešních událostí ze synchronizovaného Android kalendáře pojmenovaného Moderní střecha (nutné oprávnění). Nová událost se otevře v kalendářové aplikaci k ručnímu výběru kalendáře, času, červené barvy a potvrzení.
- Gmail: čtení nejvýše deseti nepřečtených zpráv a krátkých úryvků přes autorizovaný server; odesílání jen otevřením konceptu v e-mailové aplikaci a ručním potvrzením.
- AI: samostatné dotazy a snímky, nikoli osobní historie ChatGPT. Cenové nabídky/překlad jako textový dotaz, ne automatická integrace s účetnictvím. Obrazový rozbor není odborná revize ani posouzení bezpečnosti.

## 3. Server (AI + čtení Gmailu)

Na důvěryhodném počítači/serveru s Pythonem 3.11+:

```
cd server
python -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
python -m unittest discover
export OPENAI_API_KEY='vlastni-klic'
export APP_TOKEN="$(python -c 'import secrets; print(secrets.token_urlsafe(32))')"
# Token si bezpečně ulož a zadej v aplikaci, nezveřejňuj jej.
export OPENAI_MODEL='gpt-4.1-mini'
gunicorn --bind 127.0.0.1:8000 --timeout 120 app:app
```

Na serveru nastav HTTPS reverzní proxy na port 8000 (např. Caddy nebo Nginx s platným TLS certifikátem), omez přístup a nastav limity provozu. Aplikace přijímá pouze HTTPS. Server je určen jednomu uživateli, nikoli veřejné službě; před produkčním nasazením je potřeba audit. Nepublikuj API klíč, APP_TOKEN ani token.json. Provoz OpenAI API je placený zvlášť. Adresu HTTPS a APP_TOKEN zadej v aplikaci. Deník, import fotek a kalendář nepotřebují server.

Gmail: v Google Cloud povol Gmail API, vytvoř OAuth klienta typu Desktop, nastav consent screen a případně svůj účet jako testovacího uživatele. Stáhni `credentials.json` do serverové složky mimo Git. Spusť `python authorize_gmail.py` na počítači s prohlížečem, přihlas se a autorizuj pouze čtení. Bezpečně přenes výsledný `token.json` na server a nastav `GMAIL_TOKEN_FILE` na jeho cestu. Google Workspace může vyžadovat souhlas administrátora; testovací token může vypršet. Nikdy tyto soubory nenahrávej do repozitáře. AI serveru se neposílají e-maily automaticky.

## 4. Rokid

Nainstaluj Hi Rokid, spáruj brýle, v prototypu použij Připojit brýle. Experimentální adaptér vychází z veřejně zdokumentované CXR-L 1.0.3 a používá autorizaci, CUSTOMVIEW session, potvrzení služby i Bluetooth, otevření displeje a callback fotografie. Je napsán s reflexí kvůli neověřeným podpisům SDK; může vyžadovat úpravy po skutečné instalaci. Verze 1.0.3 byla zvolena kvůli dostupné detailní dokumentaci, ne jako nejnovější SDK. Pokud autorizace nebo displej selže, importuj snímek z Hi Rokid ručně. Při práci ve výškách se nenechávej rozptylovat displejem a hlasem.

Dokumentace:
- https://developerdoc.rokid.com/sdk?lang=en
- https://marcinmiazga.com/cxr-l-sdk/feature-development/android/connection-and-session
- https://marcinmiazga.com/cxr-l-sdk/feature-development/android/photo-capture
- https://developer.android.com/identity/providers/calendar-provider
- https://developers.openai.com/api/docs/quickstart
