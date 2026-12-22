# SensiPlus Pro (Android)

Game Booster & HUD com **Bola Flutuante discreta** (`TYPE_APPLICATION_OVERLAY`), **Control Center** completo dentro do jogo, limpeza de cache/RAM antes de iniciar, ajuste de resolução/DPI, redução de atraso de toque e estabilizador de puxada.

## Download do APK
Baixe direto: **[SensiPlusPro.apk (v3.0.0)](https://github.com/josecledsom18-dev/sensiplus-pro/raw/main/releases/SensiPlusPro.apk)**

1. Baixe o arquivo `SensiPlusPro.apk` no celular Android (8.0+).
2. Permita *"Instalar apps desconhecidos"* se o sistema solicitar.
3. Ao ativar a bola flutuante, conceda a permissão **"Sobrepor a outros apps"**.

## Funcionalidades
- **Bola Flutuante Nativa (`FloatingBallService`)**: modo discreto (auto-transparente), arrastável com trava/estabilização automática no canto e **Control Center** com todas as opções em abas (`Todas`, `HUD`, `Toque`, `Tela`, `Bola`).
- **HUD Real**: FPS em tempo real (`Choreographer`), RAM livre, temperatura da bateria e Mira Flutuante (ponto, cruz ou círculo).
- **Otimizador & Jogos**: limpa cache interno e encerra processos em 2º plano antes de abrir **Free Fire MAX**, **Free Fire** ou outros jogos instalados, além de controle real de volume de mídia.
- **Resolução, DPI & Toque**: presets de resolução (`720×1600` até `1440×3200`), DPI, tela esticada, curva de puxada, anti-tremor e gerador de script **Shizuku / ADB** (`pm trim-caches`, `wm size`, `wm density`, `pointer_speed`).

## Nota sobre permissões Android
Sem root, limpar caches de *outros* aplicativos e alterar resolução/DPI do sistema exige **Shizuku / ADB**. O próprio app gera e copia os comandos prontos com 1 toque.

## Como compilar
```bash
bash build.sh
```
Saída: `dist/SensiPlusPro.apk`.
