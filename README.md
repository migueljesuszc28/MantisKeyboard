<p align="center">
  <img src="art/logo.png" width="128" height="128" alt="Mantis Keyboard Logo" />
</p>

<h1 align="center">Mantis Keyboard</h1>

<p align="center">
  Teclado virtual nativo para Android con disposición hexagonal ergonómica o disposición QWERTY tradicional, procesamiento local de texto y personalización avanzada.
</p>

<p align="center">
  <a href="https://github.com/migueljesuszc28/mantiskeyboard/releases/latest">
    <img src="https://img.shields.io/github/v/release/migueljesuszc28/mantiskeyboard?style=flat-square&color=blue" alt="Última versión" />
  </a>
  <img src="https://img.shields.io/badge/Plataforma-Android-brightgreen?style=flat-square&logo=android" alt="Plataforma Android" />
  <img src="https://img.shields.io/badge/Lenguaje-Kotlin-purple?style=flat-square&logo=kotlin" alt="Kotlin" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose-blue?style=flat-square&logo=jetpackcompose" alt="Jetpack Compose" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/Licencia-MIT-green?style=flat-square" alt="Licencia MIT" />
  </a>
</p>

---

<p align="center">
  <img src="art/presentacion.jpg" width="28%" alt="Presentacion" />
</p>

---

## Características Principales

- **Distribuciones Hexagonal y QWERTY:** Disposición hexagonal ergonómica optimizada para escribir con pulgares y modo QWERTY tradicional intercambiable al instante.
- **Escritura por Deslizamiento (Swipe) y Predicción Local:** Decodificador de gestos (`GestureDecoder` y `BeamSearchDecoder`) con predicción en vivo, autocorrección contextual, aprendizaje de patrones y calibración táctil ejecutados en el dispositivo.
- **Soporte Multilingüe y Diccionario Personal:** Diccionarios locales en Español e Inglés (`main_es.dict` / `main_en.dict`) con soporte bilingüe y gestión de términos propios en el Diccionario Personal.
- **Gestos de Edición Rápida:** Control del cursor deslizando la barra espaciadora (configurable en ajustes) y borrado rápido por palabras deslizando desde la tecla de retroceso.
- **Modos Flotante y Dividido (Split):** Teclado flotante reposicionable y escalable con activación automática opcional en modo horizontal o multiventana, además de modo dividido para pantallas amplias.
- **Paneles Integrados:**
  - **Emojis:** Categorías, búsqueda bilingüe (ES/EN) con alias y emoticonos, recientes y variantes de tono de piel y género.
  - **Portapapeles:** Historial local con soporte para texto e imágenes, elementos fijados, edición en línea y eliminación automática configurable.
  - **Credenciales:** Almacenamiento cifrado local mediante Android Security Crypto con desbloqueo biométrico.
  - **Fuentes y Símbolos:** Páginas de fuentes Unicode estilizadas, catálogo ampliado de símbolos y dictado por voz.
  - **Funciones y Accesos Rápidos:** Panel de acciones reordenables y atajos personalizables en la barra de sugerencias.
- **Personalización Visual y Dimensiones:** Editor de temas con imágenes de fondo recortables y extracción automática de paleta, colores individuales por tecla, tema **Material 3 Dinámico**, dimensiones independientes para hexagonal y QWERTY, redimensionado en tiempo real y fila numérica configurable (*siempre*, *solo contraseñas* o *desactivada*).
- **Tipografías y Copias de Seguridad:** Selector de fuentes personalizadas (locales o Google Fonts) y respaldo/restauración local de ajustes, temas y diccionario.

---

## Sistema de Interfaz Liquid Glass

Mantis Keyboard incorpora un sistema visual translúcido con desenfoque de fondo y refracción en tiempo real impulsado por `Kyant0/backdrop`:

1. **Captura de Fondo (`Backdrop`):** Mediante `rememberLayerBackdrop()`, `Modifier.layerBackdrop(...)` y `rememberCombinedBackdrop(...)`, el teclado y los paneles con desplazamiento registran los píxeles de las capas inferiores.
2. **Muestreo y Refracción (`liquidGlass`):** Las superficies superiores (barra de sugerencias, contenedores flotantes, botones y menús) aplican `Modifier.liquidGlass(...)` para muestrear, desenfocar y refractar el fondo capturado.
3. **Modos y Compatibilidad:** Permite elegir entre el modo **Liquid** (con refracción, lente, profundidad y aberración cromática configurables) y el modo **Transparent** (superficie translúcida ligera), con fallback automático en dispositivos sin soporte de `RenderEffect` (anteriores a Android 12).

---

## Privacidad y Permisos

El procesamiento de texto, predicciones, aprendizaje de escritura, portapapeles y credenciales se ejecuta **100% de forma local** en el dispositivo, sin telemetría ni envío de datos de escritura a servidores externos.

Los permisos declarados en `AndroidManifest.xml` se utilizan únicamente para:
- **`VIBRATE`:** Respuesta háptica al pulsar teclas.
- **`RECORD_AUDIO`:** Dictado por voz bajo demanda cuando el usuario pulsa el botón de micrófono.
- **`INTERNET`:** Descarga opcional de tipografías desde Google Fonts en el selector de fuentes (el servicio de teclado no envía texto ni estadísticas por red).
- **`READ_MEDIA_IMAGES` / `READ_EXTERNAL_STORAGE` (hasta API 32):** Selección de imágenes de fondo personalizadas para temas y manejo de imágenes en el portapapeles.

---

## Arquitectura del Proyecto

```text
app/src/main/java/com/example/mantiskeyboard/
├── di/                 # Módulos de inyección de dependencias (Hilt)
├── data/               # Repositorios, DataStore, respaldo, credenciales y emojis
├── logic/
│   ├── engine/         # Motor de predicción, autocorrección, swipe y diccionarios
│   └── managers/       # Gestores de portapapeles, voz y respuesta háptica/sonora
├── service/            # KeyboardService (InputMethodService) y edición de texto
├── viewmodel/          # ViewModels de teclado y diccionario personal
└── ui/
    ├── component/      # Sistema Liquid Glass (GlassEffect, botones, splash)
    ├── keyboard/       # Canvas del teclado, layouts, popups y paneles integrados
    ├── settings/       # Ajustes, editor de temas, dimensiones, fuentes y credenciales
    └── theme/          # Esquemas de color y tipografía Material 3
```

---

## Créditos y Reconocimientos

Este proyecto hace uso de la siguiente librería de código abierto:

- **[Kyant0/backdrop](https://github.com/Kyant0/backdrop)** por **[Kyant0](https://github.com/Kyant0)**: Librería que proporciona el motor de captura de fondo, muestreo de píxeles, desenfoque y refracción en tiempo real (*backdrop blur* y *Liquid Glass*) para Jetpack Compose.

---

## Descarga e Instalación

Puedes descargar el archivo APK desde la sección de lanzamientos del repositorio:

[Descargar APK (Última versión)](https://github.com/migueljesuszc28/mantiskeyboard/releases/latest)

### Configuración en el dispositivo:
1. Instala el archivo `MantisKeyboard.apk` en tu dispositivo Android.
2. Abre **Ajustes** > **Sistema** > **Idiomas e introducción de texto** > **Teclado en pantalla**.
3. Activa **Mantis Keyboard** en la lista de teclados disponibles.
4. Selecciónalo como método de entrada predeterminado.

---

## Requisitos del Sistema y Tecnologías

- **Lenguaje:** Kotlin (`2.4.21`) y Java 17
- **Toolkit UI:** Jetpack Compose (Material 3) + interoperabilidad con `InputMethodService`
- **Versión mínima:** Android 8.0 (API Nivel 26)
- **Versión objetivo / compilación:** `targetSdk 36` / `compileSdk 37`
- **Sistema de construcción:** Gradle con Kotlin DSL (`build.gradle.kts`) y catálogos de versiones (`libs.versions.toml`)
- **Librerías clave:** Hilt, DataStore Preferences, AndroidX Security Crypto, Biometric, Emoji2, Palette, `Kyant0/backdrop`, ColorPicker Compose y Robolectric

---

## Compilación y Pruebas

Para clonar, compilar y ejecutar las pruebas unitarias localmente:

```bash
# Clonar el repositorio
git clone https://github.com/migueljesuszc28/mantiskeyboard.git

# Acceder al directorio del proyecto
cd mantiskeyboard

# Compilar el APK de depuración
./gradlew assembleDebug

# Ejecutar pruebas unitarias
./gradlew testDebugUnitTest

# Compilar el APK de lanzamiento (con R8/ProGuard)
./gradlew assembleRelease
```

---

## Licencia

Este proyecto está bajo la Licencia MIT. Consulta el archivo [LICENSE](LICENSE) para obtener más información.
