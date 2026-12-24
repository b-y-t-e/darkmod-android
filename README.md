# The Dark Mod na Androida

Oryginalny silnik gry [The Dark Mod](https://www.thedarkmod.com) (`stgatilov/darkmod_src`) skompilowany jako aplikacja APK.
Port nie zawiera zmienionej kopii silnika, tylko **konwerter** i **warstwę Androida**, dzięki czemu nowe wersje gry można
podstawiać jednym poleceniem.

```
upstream/      źródła gry (submoduł git) – nigdy nie są edytowane
port/rules/    reguły konwertera: co i dlaczego trzeba zmienić w źródłach
port/src/      warstwa Androida: okno i wejście (zamiast GLFW), OpenGL → OpenGL ES, dekodowanie tekstur
port/shaderconv/  tłumaczenie shaderów gry na GLSL ES w trakcie działania
port/cmake/    biblioteki zewnętrzne w wersjach, które podaje samo upstream
app/           aplikacja: sterowanie dotykowe, klawiatura, pad, kopiowanie plików gry
tools/         skrypty
```

## Instalacja na telefonie

Potrzebny jest 64-bitowy telefon z Androidem 8 lub nowszym, OpenGL ES 3.1 i około 6 GB wolnego miejsca.

1. Zainstaluj `dist/tdm-android-2.14.apk` (jeśli go nie masz, najpierw go zbuduj, patrz niżej).
2. Wgraj pliki gry **w tej samej wersji** (2.14, z katalogu zainstalowanej gry na PC). APK ich nie zawiera ze względu na licencję.
   - przez USB z włączonym debugowaniem: `python tools/push_data.py D:\Games\TheDarkMod`
     (potrzebny Python i `adb` z [SDK Platform Tools](https://developer.android.com/tools/releases/platform-tools))
   - albo skopiuj katalog gry do telefonu, np. do `Download/TheDarkMod`, uruchom aplikację i wskaż ten folder
     (na czas kopiowania potrzeba dwa razy więcej miejsca; potem folder można usunąć).
     Pliki można wgrać ponownie w każdej chwili: przytrzymaj ikonę aplikacji i wybierz „Importuj pliki gry”. Zapisy i misje pobrane na telefonie zostają.
     Kopia zapasowa zapisów: `adb pull /sdcard/Android/data/io.github.tdmandroid/files/darkmod/fms`.
3. Uruchom aplikację. Pierwsze wczytanie misji trwa dłużej.

Ustawienia jakości na start są obniżone (rozdzielczość 60%, tekstury do 512). Zmienisz je w menu gry: Settings → Video.

## Sterowanie

Lewa część ekranu to gałka ruchu (wychylenie poza okrąg = bieg), reszta to rozglądanie się. W menu dotknięcie działa jak
kliknięcie, a przycisk ABC otwiera klawiaturę. BLOCK to blok mieczem albo obracanie trzymanego przedmiotu.
Przeciągnięcie palca z ATTACK, USE lub BLOCK obraca widok, więc można celować z naciśniętym przyciskiem.
Strzałki WPN zmieniają broń i przewijają strony książek. Gest „wstecz” to Esc.
Wyjście z gry do innej aplikacji otwiera menu gry. Przed dłuższą przerwą zapisz stan: Android może zamknąć aplikację w tle.
Działają też klawiatura i pady – z domyślnymi klawiszami gry; przyciski na ekranie zakładają, że ich nie zmieniono.
Użycie pada chowa przyciski do następnego dotknięcia ekranu. Mysz działa jak palec, nie obraca widoku bez wciśniętego przycisku.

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
Po instalacji nowego APK trzeba jeszcze raz wgrać pliki gry w nowej wersji; aplikacja sama o to poprosi. Pobrane misje, ustawienia i zapisy zostają,
ale zapis ze starszej wersji gra może wczytać tylko od początku misji, więc najlepiej najpierw dokończyć zaczętą misję.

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

Silnik: GPL v3 (z dodatkowymi warunkami id Software, patrz `upstream/LICENSE.txt`), więc udostępniając APK, trzeba udostępnić też te źródła.
Pliki gry mają osobną licencję (CC BY-NC-SA) i nie są częścią tego projektu.
