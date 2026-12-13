# Mali Lab 0.4.2

Wersja testowa na Android ARM64, oparta na iDroid v0.4 (b3ab055). Instaluje się jako aktualizacja Mali Lab 0.4.1 w pakiecie `dev.malilab.panel`.

- Dotknięcia mają osobne miejsca od gestów powrotu i przejścia do ekranu głównego. Anulowana lub przerwana sekwencja zwalnia wszystkie aktywne dotknięcia Androida.
- Panel wysyła czas i próbkę tego samego dotknięcia razem. Po zerwaniu połączenia odrzuca zaległe zdarzenia. Wysyła dotknięcia, kiedy panel ma prawidłowe wymiary, i filtruje nieprawidłowe współrzędne.
- Przycisk Lab przeniesiono nad obszar klawiatury ekranowej.

Klawiaturę ekranową obsługuje sam iOS. Sprawdzenie tej klawiatury i przyczyny zgłoszonej awarii w iOS wymaga uruchomienia wersji na telefonie. Jeżeli awaria się powtórzy, w ustawieniach Mali Lab można udostępnić logi przed ponownym uruchomieniem iOS. Opcje „CPU recovery mode” i „Restart iOS” umożliwiają porównanie trybu CPU z GPU.

Instrukcja kompilacji GPU z wersji 0.4.1 znajduje się w `Mali-Lab-0.4.1.md`. `build-apk.py` kompiluje wersję 0.4.2 i używa tych samych bibliotek Android ARM64 oraz podpisu Mali Lab.
