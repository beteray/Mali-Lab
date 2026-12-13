# Mali Lab 0.4.1

Wersja testowa na Android ARM64, oparta na iDroid v0.4 (b3ab055). Oficjalny APK użyty do przygotowania wydania ma SHA-256 97b92b83d5e005abaaf82fc82d21cccb77fa3340f2cdf9d8c10118683c21f679.

Pakiet dev.malilab.panel, podpis i położenie zainstalowanych danych iOS pozostają takie jak w dotychczasowym Mali Lab. Zasoby i binaria oficjalnego iDroid v0.4, w tym ikernel, przygotowanie firmware, aparat i Apple Watch, pochodzą z wydania v0.4. Android poprosi o dostęp do kamery przy pierwszym użyciu aplikacji Aparat. Oficjalny iDroid ma osobny pakiet.

Na sterownikach takich jak Immortalis-G925 bez nullDescriptor renderer używa zastępczych zasobów Vulkan, opartych na zmianach z PR #94 (623c2694) dopasowanych do kodu v0.4. Oryginalny sposób obsługi nullDescriptor obowiązuje na urządzeniach, które go zgłaszają. Nieobsługiwane funkcje są sprawdzane przy tworzeniu i wykonywaniu pipeline. Zasób zastępczy ma ograniczenia dla niektórych typów tekstur i shaderów odwołujących się do niezwiązanych deskryptorów.

Zachowano opcje odświeżania 60 i 120 Hz, tryb CPU, przypinanie ekranu, licznik klatek GPU i SurfaceFlingera oraz P95. Na iPhonie wyjściowy bufor GPU może też mieć skalę 85% lub 75%. W 120 Hz budżet jednej klatki wynosi około 8,33 ms. Produkcja klatek i tryb ekranu zależą od sprzętu, aplikacji i HyperOS.

## Źródła i budowanie

- Znaczniki iDroid i pinned reims-vgpu/metal2vulkan określa scripts/gpu-sources.sh. Plik gpu/patches/metal2vulkan.patch zawiera poprawki v0.4 oraz zmiany G925.
- build-renderer.ps1 odtwarza bibliotekę renderera i pakiet kompilujący shadery na Windowsie z przygotowanych drzew build/gpu-src/reims-vgpu i build/gpu-src/metal2vulkan. Używa Rust 1.98.1, vendora offline i biblioteki standardowej dla Android ARM64.
- build-display.py odtwarza hosta GPU, JNI i przekaźnik z tego samego renderera i Android NDK r29.
- build-apk.py odtwarza Java i zasoby razem z przygotowanymi bibliotekami, używając oficjalnego APK v0.4 do pozostałych binariów. Aktualizacja istniejącej instalacji wymaga tego samego podpisu.

