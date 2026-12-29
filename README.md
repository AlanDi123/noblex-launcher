# NOBLEX LAUNCHER

Launcher Android TV independiente, sin publicidad ni recomendaciones patrocinadas. Diseñado para navegar con control remoto y funcionar sin conexión; solo la comprobación de actualizaciones requiere internet.

> NOBLEX LAUNCHER es un proyecto comunitario independiente y no está afiliado a Noblex, Changhong, Google ni Android TV.

## Estado

Candidato de release `0.2.0-rc.1` (no publicado; ver `RELEASE_READINESS.md`). El código fuente está publicado en [GitHub](https://github.com/AlanDi123/noblex-launcher). El APK de depuración se compiló e instaló en el TV para validar la interfaz, el foco DPAD, el menú contextual y la apertura de aplicaciones. Google TV permanece como HOME predeterminado; no hay un release firmado hasta que se configure y respalde una clave de release permanente.

## Funciones

- HOME Android TV y catálogo de aplicaciones consultado al sistema.
- Categorías editables, favoritos, orden y ocultación persistentes.
- Reloj de 12 o 24 horas, fecha, saludo y foco visible para control remoto.
- **Apariencia:** cinco estilos rápidos (Clásico, Cine, Neón, Minimalista, Catálogo), color de acento (también según el fondo), esquinas, tamaño de tarjetas, fila o cuadrícula, zoom del foco y velocidad de animación. Los cambios se ven al instante con ◀ ▶.
- **Fondos:** la foto incluida (con atribución), escenas generadas en el propio televisor a la resolución de su interfaz, o una imagen del usuario.
- **Rendimiento adaptable:** mide el tiempo real de cada fotograma y atiende los avisos de temperatura y memoria de Android; baja los efectos si el televisor no llega y los recupera cuando hay margen. También puede fijarse a mano.
- **Imagen y vídeo:** muestra resolución, frecuencia, HDR y decodificadores por hardware. Si el televisor ofrece varios modos de pantalla, permite probarlos con vuelta automática a los 15 segundos.
- Búsqueda de aplicaciones, teclas 1–9 para abrir favoritos y reloj de reposo opcional.
- Entradas TV con estado real; el cambio usa la API pública `TvContract` (verificado por estado del sistema, pendiente de confirmación visual; ver `COMPATIBILITY.md`).
- Comprobación manual/periódica de releases, validación SemVer/versionCode/SHA-256/URL oficial/firma y entrega a PackageInstaller.

### Qué no puede hacer

Un launcher no cambia la resolución ni la calidad del vídeo de otras aplicaciones (Netflix, YouTube…): cada una decide la suya. Tampoco modifica la frecuencia del procesador; lo que hace es ajustar su propio consumo. El modo de pantalla es una petición que Android puede ignorar.

## Construcción

Requiere JDK 17, Android SDK Platform 35, Android Build Tools 35 y Gradle Wrapper.

```sh
./gradlew testDebugUnitTest lint assembleDebug
```

Las pruebas dibujan las pantallas reales con Robolectric. Para guardarlas como PNG:

```sh
./gradlew testDebugUnitTest -Pscreenshots=/ruta/de/salida
```

Para instalar de forma manual en un dispositivo conectado:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

No cambies el HOME predeterminado hasta validar la aplicación. Mantén instalado y habilitado el launcher original.

## Seguridad de publicación

La identidad de paquete es `io.github.alandi123.noblexlauncher` y no debe cambiar. No se incluyen claves, contraseñas, APK del fabricante, identificadores del televisor ni credenciales. Los releases deben usar una clave permanente respaldada de forma segura; Android requiere confirmación del usuario para instalar actualizaciones.

Consulta `SIGNING.md`, `RELEASE_READINESS.md`, `INSTALLATION.md`, `UPDATES.md`, `ROLLBACK.md` y `COMPATIBILITY.md` antes de distribuir o instalar una versión estable.
