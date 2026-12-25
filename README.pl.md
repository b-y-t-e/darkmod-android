# The Dark Mod na Androida

*[English](README.md)*

**[Pobierz aplikację](https://greysource.eu/darkmod-android/)**

Oryginalny silnik gry [The Dark Mod](https://www.thedarkmod.com) (`stgatilov/darkmod_src`) skompilowany jako aplikacja APK.
To nieoficjalny, darmowy port, który nie jest dziełem The Dark Mod Team.

| | |
|---|---|
| ![Menu główne](docs/home.jpg) | ![Gra ze sterowaniem dotykowym](site/game.jpg) |
| ![Misje](docs/missions.jpg) | ![Torba](docs/bag.jpg) |

Port nie zawiera zmienionej kopii silnika, tylko **konwerter** i **warstwę Androida**, dzięki czemu nowe wersje gry można
podstawiać jednym poleceniem.

```
upstream/      źródła gry (submoduł git) – nigdy nie są edytowane
port/rules/    reguły konwertera: co i dlaczego trzeba zmienić w źródłach
port/src/      warstwa Androida: okno i wejście (zamiast GLFW), OpenGL → OpenGL ES, dekodowanie tekstur
port/shaderconv/  tłumaczenie shaderów gry na GLSL ES w trakcie działania
port/gamefiles/  pobieranie plików gry kodem oficjalnego instalatora (osobna biblioteka)
port/cmake/    biblioteki zewnętrzne w wersjach, które podaje samo upstream
app/           aplikacja: sterowanie dotykowe, klawiatura, pad, pobieranie i kopiowanie plików gry
design/        makieta sterowania (HTML)
site/          strona do pobierania aplikacji
tools/         skrypty
version.txt    numer wersji aplikacji, podnosi go tools/deploy.py
```

## Instalacja na telefonie

Potrzebny jest 64-bitowy telefon z Androidem 8 lub nowszym, OpenGL ES 3.1 i około 6 GB wolnego miejsca.

1. Zainstaluj APK z [greysource.eu/darkmod-android](https://greysource.eu/darkmod-android/) albo własny (`dist/tdm-android-2.14.apk`, patrz „Budowanie”).
2. Uruchom aplikację i dotknij „Pobierz grę” (od wersji 0.4). Pobierze około 5 GB z serwerów The Dark Mod, tych samych, z których korzysta oficjalny instalator.
   Pobieranie można przerwać i dokończyć później: gotowe paczki zostają. Ekran z postępem musi być otwarty, bo Android wstrzymuje aplikacje w tle.
3. Pierwsze wczytanie misji trwa dłużej.

Przytrzymaj ikonę aplikacji i wybierz „Pliki gry”, żeby sprawdzić pliki i pobrać na nowo te uszkodzone. Zapisy, ustawienia i misje pobrane na telefonie zostają.
Kopia zapasowa zapisów: `adb pull /sdcard/Android/data/io.github.tdmandroid/files/darkmod/fms`.

Kto ma już grę na PC **w tej samej wersji** (2.14), może ją wgrać zamiast pobierać:
   - przez USB z włączonym debugowaniem: `python tools/push_data.py D:\Games\TheDarkMod`
     (potrzebny Python i `adb` z [SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools))
   - albo skopiuj katalog gry do telefonu, np. do `Download/TheDarkMod`, uruchom aplikację i wskaż ten folder
     (na czas kopiowania potrzeba dwa razy więcej miejsca; potem folder można usunąć).

Gdy wyjdzie nowa wersja, w menu gry pojawi się złota ramka „Nowa wersja”. Wybranie jej pobiera nową wersję i otwiera instalator Androida.
Zapisy, misje, ustawienia i pliki gry zostają. Aplikacja pyta o nową wersję przy uruchomieniu i wysyła przy tym tylko zwykłe zapytanie o plik `version.json`.

Ustawienia jakości na start są obniżone (rozdzielczość 60%, tekstury do 512). Zmienisz je w menu gry: Ustawienia → Obraz.

Język całej aplikacji i gry wybiera się w jednym miejscu: Ustawienia → Gra → Język. Na początku jest taki jak w telefonie.

## Sterowanie

Pełną ściągę dla pada i dotyku oraz ustawienia (wielkość, układ dla leworęcznych, szybkość rozglądania) pokazuje w grze karta
„Sterowanie”: przycisk na ekranie pauzy i zakładka w ustawieniach.

**Dotyk.** Lewa część ekranu to chodzenie: blisko środka skradanie, dalej chód, poza okręgiem bieg. Reszta ekranu to rozglądanie się,
a dotknięcie podświetlonej rzeczy używa jej. Przyciski pojawiają się tylko wtedy, gdy mają sens, i mówią, co zrobią („Otwórz”, „Ogłusz”, „Wespnij się”).
Dotknięcie przycisku broni wyjmuje ją lub chowa, przytrzymanie otwiera koło broni. Na pasku na dole są cztery przypięte przedmioty i torba;
dotknięcie przedmiotu używa go (miksturę trzeba przytrzymać), a przeciągnięcie z torby na pasek przypina. Przy otwartym kole i torbie czas płynie dziesięć razy wolniej.
Gest „wstecz” to pauza.

**Pad.** Pady w układzie Xboksa działają od razu, przyciski na ekranie znikają do następnego dotknięcia. Na karcie „Sterowanie”
otwartej padem można zmienić, co robi który przycisk, a w ustawieniach wrócić do układu pada z oryginalnej gry.
W menu krzyżak przechodzi między pozycjami i zmienia wartości, A wybiera albo otwiera listę możliwości, B cofa, LB i RB przełączają zakładki, a X usuwa zapis. Odprawa, sklep i napisy końcowe to nadal ekrany samej gry.

Działa też klawiatura z domyślnymi klawiszami gry (przedmiotu wybranego klawiszami nie widać na ekranie, wygodniej użyć torby). Mysz działa jak palec, nie obraca widoku bez wciśniętego przycisku.
Wyjście z gry do innej aplikacji włącza pauzę. Przed dłuższą przerwą zapisz stan: Android może zamknąć aplikację w tle.

## Aktualizacja do nowej wersji gry

```
python tools/update.py            # najnowsze wydanie (przed przejściem na nowe zapyta)
python tools/update.py --check    # tylko sprawdza, czy nowa wersja pasuje
python tools/update.py --ref trunk
```

Skrypt pobiera źródła, stosuje reguły, sprawdza na PC wszystkie shadery, kompiluje i zapisuje APK w `dist/`.
Gałąź nowego wydania powstaje już na czas beta-testów, więc sprawdź na thedarkmod.com, czy ta wersja jest dostępna dla graczy.
Jeśli autorzy gry zmienią fragment, którego dotyczy reguła, konwerter zatrzymuje się i podaje jej nazwę oraz powód,
a `upstream/` wraca do działającej wersji. Wtedy wystarczy poprawić wskazane reguły w `port/rules/` i powtórzyć polecenie.
Przy większych zmianach w grze (nowa biblioteka, nowe funkcje OpenGL) poprawki może wymagać też `port/cmake/` albo `port/src/`.
Po udanej aktualizacji zapisz nową wersję w historii projektu: `git add upstream port`, potem `git commit`.
Bez tego `git submodule update` wróci do poprzedniej.
Po instalacji nowego APK potrzebne są pliki gry w nowej wersji. Aplikacja sama o to poprosi i pobierze tylko to, co się zmieniło. Pobrane misje, ustawienia i zapisy zostają,
ale zapis ze starszej wersji gra może wczytać tylko od początku misji, więc najlepiej najpierw dokończyć zaczętą misję.

## Wydanie nowej wersji

```
python tools/deploy.py            # podnosi version.txt, buduje APK i wysyła go razem ze stroną
python tools/deploy.py --page     # sama strona; także dokończenie przerwanego wysyłania
```

Trafia to na [greysource.eu/darkmod-android](https://greysource.eu/darkmod-android/). Najpierw idzie APK, potem strona i `version.json`, z którego zainstalowane
aplikacje dowiadują się o wydaniu, a na końcu znikają z serwera **wszystkie** inne pliki z tego katalogu. Dane konta FTP nie są w repozytorium:
skrypt czyta `../sync/ftp_credentials.json` albo plik podany w zmiennej `DARKMOD_FTP`. Skrypt odmawia, gdy na serwerze jest już nowsza wersja
niż w `version.txt`. Po wydaniu zapisz i wypchnij zmiany (`version.txt` też),
bo strona odsyła po źródła na GitHuba.

Aktualizacje działają tylko wtedy, gdy każde wydanie ma ten sam podpis, więc **zrób kopię `~/.android/debug.keystore`**. Bez tego pliku użytkownicy musieliby
odinstalować aplikację i pobrać pliki gry od nowa.
Kopia zainstalowana z Google Play nie sprawdza aktualizacji sama. Przed wysłaniem tam aplikacji usuń z `AndroidManifest.xml` uprawnienie
`REQUEST_INSTALL_PACKAGES` i `UpdateProvider`, a z kodu `Updater` i `Release`, bo sklep ich nie przyjmuje.

## Budowanie

Wymagania: Python 3.12+, CMake 3.25+, Ninja, Git, gcc lub clang dla PC (na Windows MinGW-w64 gcc), JDK 17–24, Android SDK (platforma 36) z NDK 26 lub nowszym,
około 5 GB wolnego miejsca. Na Linuksie zamiast `python` może być potrzebne `python3`.
Na Windows ścieżka do projektu nie może zawierać polskich liter.

```
git submodule update --init
python tools/build.py                                     # telefony (arm64)
python tools/build.py --abi arm64-v8a --abi x86_64        # także emulator
python tools/smoke_test.py --saveload --background        # test na podłączonym urządzeniu
```

APK jest podpisany lokalnym kluczem debugowania, czyli nadaje się do własnego użytku, a nie do sklepu.
APK z innego komputera ma inny klucz i nie zaktualizuje już zainstalowanej aplikacji; skopiuj wtedy plik `~/.android/debug.keystore`.

Błędy grafiki na konkretnym telefonie: `adb shell setprop debug.tdm.gl 1`, uruchom grę i obejrzyj `adb logcat -s tdm-gl`.

## Licencje

Silnik i ten port: [GPL v3](LICENSE) (silnik z dodatkowymi warunkami id Software, patrz `upstream/LICENSE.txt`), więc udostępniając APK, trzeba udostępnić też te źródła.
Pliki gry mają osobną licencję (CC BY-NC-SA 3.0) i nie są częścią tego projektu. Wyjątkiem są obrazki na przyciskach
(`app/app/src/main/res/drawable-nodpi/`), zrzuty ekranu w `docs/` i obrazy w `site/`, zrobione z modeli i tekstur gry, więc obowiązuje je ta sama licencja:
autorzy to The Dark Mod Team, a obrazków nie wolno używać komercyjnie.
Czcionka Alegreya Sans: SIL Open Font License, patrz `app/app/src/main/assets/AlegreyaSans-OFL.txt`.
