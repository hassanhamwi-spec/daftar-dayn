# Daftar Dayn · دفتر دين

[English](README.md) · [العربية](README.ar.md) · [Français](README.fr.md) · **Español** · [Türkçe](README.tr.md)

Una pequeña aplicación Android **gratuita, de código abierto y sin conexión para llevar las deudas y pagos diarios de un negocio o gasolinera**. Escribes mensajes cortos en una pantalla tipo chat («سامي 75000», «سداد سامي 20000»); la app lleva el libro, te pide confirmación antes de entradas ambiguas o de riesgo y genera un informe de cierre diario.

Nació como herramienta personal de un contable de gasolinera, en lugar del cuaderno de papel. Se creó con ayuda de IA (Claude). Se comparte para que otras personas la prueben y digan qué les gustaría añadir.

> **Importante: por ahora la interfaz y los comandos están solo en árabe.** Una interfaz en español o inglés es un posible paso futuro; dinos si la quieres.

## Qué hace
- Registra deudas y pagos por nombre, en libras libanesas (importes enteros; el dólar es solo informativo).
- Pregunta antes de adivinar: nombres parecidos, importes grandes, pagos de más, fusiones, cancelaciones y cierre del día requieren confirmación.
- Diario de solo adición: nada se borra; las correcciones son asientos inversos.
- Informe de cierre diario en archivo de texto y extracto de la caja de aceites para gasolineras.
- Funciona **sin conexión**, **sin permisos de Android**; los datos se quedan en tu dispositivo.

## Con honestidad
- Es una **herramienta de borrador/libreta diaria, no un software contable certificado**, **sin ninguna garantía** (ver licencia). Revisa tú mismo las cifras importantes.
- Cada día empieza de cero; exporta tu informe antes de actualizar la app.
- La interfaz Android solo se ha probado a mano en un teléfono; la lógica central tiene ~1.470 comprobaciones automáticas.

## Compilar y probar
Requisitos: JDK 17, Gradle 8.14.x, Android SDK (API 35).

```bash
gradle :app:testDebugUnitTest
gradle :app:assembleDebug
```
`app/src/main/assets/station_config.txt` contiene el tipo de cambio inicial y una lista de aceites; **los precios son ejemplos del uso personal del autor. Cámbialos antes de usar la app.**

## Comentarios
Abre un **Issue** (error, idea) o una **Discussion**. Pregunta clave: *«¿Qué te gustaría que hiciera la app y no hace?»*

## Traducciones
Los README en otros idiomas se escribieron con ayuda de IA y **no han sido revisados por hablantes nativos**. Las correcciones son bienvenidas.

## Licencia y créditos
Bajo la [licencia Apache 2.0](LICENSE). Copyright 2026 Hasan Hamwi (حسن الحموي). Ver [NOTICE](NOTICE).
El nombre y el del autor no se licencian como marca; el icono/imagen incluidos son genéricos.
