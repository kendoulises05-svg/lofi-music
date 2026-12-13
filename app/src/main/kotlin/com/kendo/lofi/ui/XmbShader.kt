package com.kendo.lofi.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb

/**
 * El fondo PS3 dibujado por la tarjeta gráfica (Android 13+): varias capas de «tela» transparente
 * que ondulan cada una a su ritmo (frecuencias que no coinciden, así casi nunca se repite), con un
 * filo brillante, un halo suave y chispitas que titilan alrededor. Corre a 60 cuadros sin cargar al
 * procesador: cada cuadro es solo un rectángulo con 4 números nuevos.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class XmbShader {
    private val shader = RuntimeShader(SRC)

    fun brush(
        width: Float,
        height: Float,
        seconds: Float,
        top: Color,
        bottom: Color,
        accent: Color,
        accent2: Color,
        light: Boolean,
        glow: Float,
    ): ShaderBrush {
        shader.setFloatUniform("res", width, height)
        // El reloj da la vuelta cada ~3 horas para no perder precisión en los float
        shader.setFloatUniform("t", seconds % 10_000f)
        shader.setColorUniform("top", top.toArgb())
        shader.setColorUniform("bottom", bottom.toArgb())
        shader.setColorUniform("c1", accent.toArgb())
        shader.setColorUniform("c2", accent2.toArgb())
        shader.setFloatUniform("glow", glow)
        shader.setFloatUniform("light", if (light) 1f else 0f)
        return ShaderBrush(shader)
    }

    private companion object {
        const val SRC = """
uniform float2 res;
uniform float t;
layout(color) uniform half4 top;
layout(color) uniform half4 bottom;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
uniform float glow;
uniform float light;

// Altura de la capa k en x (en anchos de pantalla). Cuatro ondas con velocidades que no coinciden
float sheet(float x, float k) {
    // Ondas largas y lisas; las capas casi paralelas, se separan y se juntan despacio
    return 0.070 * sin(x * 1.15 + t * 0.47 + k * 0.55)
         + 0.038 * sin(x * 2.05 - t * 0.33 + k * 0.95)
         + 0.012 * sin(x * 3.70 + t * 0.61 + k * 1.70);
}

float hash(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}

half4 main(float2 p) {
    float2 uv = p / res;
    // Degradado: claro arriba (el color del tema) y oscuro abajo, como el XMB
    half3 col = mix(top.rgb, bottom.rgb, half(smoothstep(0.0, 1.0, uv.y)));

    // Coordenadas en anchos de pantalla, con el centro de la cinta un poco abajo de la mitad
    float y = (p.y - res.y * 0.56) / res.x;
    float x = uv.x * 3.2;
    // La cinta hace una «U»: sube en las orillas
    float u = (uv.x - 0.5) * 2.0;
    float base = -0.20 * u * u + 0.03 * sin(t * 0.23);

    half3 ink = half3(mix(float3(1.0), float3(c2.rgb), 0.35 + 0.4 * light));
    half3 acc = half3(0.0);
    for (int i = 0; i < 6; i++) {
        float k = float(i);
        float c = base + sheet(x, k) + (k - 2.5) * 0.013;
        float d = y - c;
        // Grosor de la tela: cambia a lo largo y con el tiempo
        float th = 0.06 + 0.05 * (0.5 + 0.5 * sin(x * 1.1 - t * 0.29 + k * 2.1));
        // Brillo que corre por la capa (no todas brillan en el mismo lugar)
        float shine = 0.55 + 0.45 * sin(x * 0.9 + t * (0.27 + 0.05 * k) + k * 1.3);
        float body = smoothstep(-0.002, 0.004, d) * (1.0 - smoothstep(0.0, th, d));
        float edge = 1.0 - smoothstep(0.0, 0.0028, abs(d));
        float halo = 1.0 - smoothstep(0.0, 0.05, abs(d));
        half3 tint = half3(mix(float3(c1.rgb), float3(c2.rgb), k / 5.0));
        acc += tint * half(body * 0.13 * shine) + ink * half(edge * 0.36 * shine + halo * 0.03);
    }

    // Chispitas: una por celda (solo algunas), cerca de la cinta, avanzando despacio y titilando
    float cell = res.x * 0.035;
    float2 q = float2(p.x + t * res.x * 0.012, p.y) / cell;
    float2 id = floor(q);
    float h = hash(id);
    if (h > 0.82) {
        float2 pos = float2(hash(id + 3.1), hash(id + 7.7));
        float dist = length(fract(q) - pos) * cell;
        float near = 1.0 - smoothstep(0.05, 0.28, abs((id.y + pos.y) * cell / res.x - (res.y * 0.56) / res.x - base));
        float twinkle = 0.5 + 0.5 * sin(t * (1.0 + 2.0 * h) + h * 40.0);
        float r = 1.0 + 1.5 * hash(id + 1.3);
        acc += ink * half((1.0 - smoothstep(0.0, r, dist)) * twinkle * near * 0.9);
    }

    col += acc * half(glow);
    return half4(col, 1.0);
}
"""
    }
}
