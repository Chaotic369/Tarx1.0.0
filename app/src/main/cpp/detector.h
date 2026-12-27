// Finds a sharp sound in live audio and describes its first ~11 ms. No allocation, safe in the audio callback.
#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>

constexpr int FEATS = 20;
constexpr int BANDS = 16;

struct Sound { float f[FEATS]; float level; int window; };

class Detector {
public:
    void reset(int rate) {
        sr = rate > 0 ? rate : 48000;
        N = sr >= 32000 ? 512 : 256;   // ~11 ms at 48 kHz
        fill = hopN = 0; capturing = false; hopE = 0; prev = 0; floorRms = 0.003f;
        cool = sr / 10;   // ignore the start-up pop
        hpX = hpY = 0;
        hpA = 1.0f / (1.0f + 2.0f * 3.14159265f * 90.0f / sr);
    }
    void setRatio(float r) { fast = r < 0; ratio = fast ? -r : r; }   // negative = beat mode

    // True once per detected sound; `out` is then filled.
    bool push(float in, Sound &out) {
        const float x = hpA * (hpY + in - hpX);   // removes rumble and DC
        hpX = in; hpY = x;
        hist[histPos] = x; histPos = (histPos + 1) % HOP;
        hopE += x * x;
        if (cool > 0) --cool;
        if (capturing) {
            buf[fill++] = x;
            if (fill >= N) { describe(out); capturing = false; cool = sr * (fast ? 4 : 9) / 100; hopE = 0; hopN = 0; return true; }
        }
        if (++hopN >= HOP) {
            const float rms = std::sqrt(hopE / HOP);
            if (!capturing && cool == 0 && rms > 0.012f && rms > floorRms * ratio && rms > prev * 1.6f) {
                capturing = true; fill = 0;
                for (int i = 0; i < HOP; ++i) buf[fill++] = hist[(histPos + i) % HOP];   // keep the attack
            } else if (!capturing) {
                floorRms += (rms - floorRms) * (rms < floorRms ? 0.2f : 0.01f);
                floorRms = std::max(floorRms, 0.001f);
            }
            prev = rms; hopE = 0; hopN = 0;
        }
        return false;
    }

private:
    static constexpr int HOP = 128;
    bool fast = false;
    int sr = 48000, N = 1024, fill = 0, hopN = 0, histPos = 0, cool = 0;
    bool capturing = false;
    float buf[1024] = {}, hist[HOP] = {}, re[1024] = {}, im[1024] = {};
    float hopE = 0, prev = 0, floorRms = 0.003f, ratio = 5.0f, hpX = 0, hpY = 0, hpA = 0.99f;

    void fft() {
        for (int i = 1, j = 0; i < N; ++i) {
            int bit = N >> 1;
            for (; j & bit; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { std::swap(re[i], re[j]); std::swap(im[i], im[j]); }
        }
        for (int len = 2; len <= N; len <<= 1) {
            const float a = -2.0f * 3.14159265f / len, wr = std::cos(a), wi = std::sin(a);
            for (int i = 0; i < N; i += len) {
                float cr = 1, ci = 0;
                for (int k = 0; k < len / 2; ++k) {
                    const int p = i + k, q = p + len / 2;
                    const float tr = re[q] * cr - im[q] * ci, ti = re[q] * ci + im[q] * cr;
                    re[q] = re[p] - tr; im[q] = im[p] - ti; re[p] += tr; im[p] += ti;
                    const float n = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = n;
                }
            }
        }
    }

    void describe(Sound &out) {
        float peak = 0, e1 = 1e-9f, e2 = 1e-9f; int zc = 0;
        for (int i = 0; i < N; ++i) {
            const float v = buf[i];
            peak = std::max(peak, std::fabs(v));
            (i < N / 2 ? e1 : e2) += v * v;
            if (i && (v >= 0) != (buf[i - 1] >= 0)) ++zc;
            const int tail = N - 1 - i;   // taper only the end: the attack is at the start
            re[i] = tail < N / 8 ? v * tail / (N / 8.0f) : v; im[i] = 0;
        }
        fft();
        const float lo = 150.0f, hi = std::min(9000.0f, sr * 0.45f);
        float band[BANDS], mean = 0, logSum = 0, lin = 0;
        for (int b = 0; b < BANDS; ++b) {
            int a = (int)(lo * std::pow(hi / lo, (float)b / BANDS) * N / sr);
            int z = (int)(lo * std::pow(hi / lo, (float)(b + 1) / BANDS) * N / sr);
            z = std::max(z, a + 1);
            float e = 1e-9f;
            for (int k = a; k < z; ++k) e += re[k] * re[k] + im[k] * im[k];
            e /= (z - a);
            band[b] = std::log10(e); mean += band[b]; logSum += std::log(e); lin += e;
        }
        mean /= BANDS;
        for (int b = 0; b < BANDS; ++b) out.f[b] = std::max(-2.0f, std::min(2.0f, band[b] - mean));   // loudness does not matter
        out.f[16] = std::max(-3.0f, std::min(3.0f, std::log10(e2 / e1)));                  // how fast it dies
        out.f[17] = std::min(3.0f, 6.0f * zc * sr / (N * 48000.0f));                       // brightness
        out.f[18] = 3.0f * std::exp(logSum / BANDS) / (lin / BANDS);                       // noise-like vs tonal
        out.f[19] = std::min(3.0f, peak / std::sqrt((e1 + e2) / N) / 3.0f);                // spikiness
        out.level = peak; out.window = N;
    }
};
