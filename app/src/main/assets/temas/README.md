# Apariencias de Lofi Music (.lofitema)

Cada archivo de esta carpeta es un preset que viene con la app. Salen en Ajustes › apariencia en
el orden de su nombre de archivo (`01-…`, `02-…`). Para proponer uno nuevo, agrega un
`.lofitema` aquí y abre un pull request; no hace falta tocar código.

Desde la app también se puede exportar cualquier preset (Ajustes › apariencia › compartir o importar)
y abrir o pegar el de otra persona.

## Formato

Es JSON. Solo `lofitema` es obligatorio; lo que falte o no se reconozca toma su valor normal.

```json
{
  "lofitema": 2,
  "nombre": "DedSec",
  "style": "ctos",
  "variant": "dedsec",
  "mode": "amoled",
  "accent": "#2bf5a0",
  "coverAccent": false,
  "bg": "textura",
  "layout": "caratula",
  "bar": "bloques",
  "effects": ["cursor", "glitch"]
}
```

| Clave | Valores |
|---|---|
| `nombre` | hasta 28 letras |
| `style` | `ctos`, `xmb` |
| `variant` | ctos: `ctos` `dedsec` `fosforo` `ambar` `zorro` `carmin` `synthwave` `lila` `hielo` `menta` `oro` `grafito` · xmb: `mes` (cambia cada mes) `enero` `febrero` … `diciembre` |
| `mode` | `oscuro`, `amoled` (negro puro), `claro`, `auto` (claro de 7 a 19 h) |
| `accent` | opcional, `#rrggbb`: tu color en lugar del de `variant` |
| `coverAccent` | `true`: el acento sale de la carátula de cada canción |
| `bg` | fondo de Sonando: `plano` `difuminada` `textura` `degradado` |
| `layout` | Sonando: `caratula` `disco` `completa` |
| `bar` | barra: `rayitas` `linea` `bloques` `onda` |
| `effects` | ctos: `cursor` `crt` `glitch` `visual` · xmb: `visual` |

Los archivos de la versión 1 (Lofi 1.16, con estilos `lofi` o `escritorio`) se siguen abriendo: pasan a ctOS
y su color propio queda como `accent`.
