# Despertar REM — App Android (Kotlin)

Aplicativo Android nativo para detectar **bufadas/sopros curtos e leves em sequencia** (faceis de fazer pelo diafragma/nariz) e disparar alarme + vibracao forte **mesmo com a tela apagada e bloqueada**.

## O que este projeto faz
- **Foreground Service de microfone (`foregroundServiceType="microphone"`)** + **`PARTIAL_WAKE_LOCK`** para manter o audio sendo analisado com a tela bloqueada.
- **Alarme que fura o silencioso (`AudioAttributes.USAGE_ALARM`)**: sirene sintetica em tempo real (sem arquivos MP3 externos) ou toque de alarme do sistema + vibracao continua + tela de alarme em tela cheia (`fullScreenIntent`) que acende o visor por cima do bloqueio.
- **Algoritmo adaptativo** com calibracao automatica de ruido ao iniciar (8s), filtro do ronco grave de ventilador e vento, 3 perfis (`Super leve`, `Padrao`, `Sopro forte`), filtro anti-ruido continuo e histerese.
- **Modo Cabeceira** (tela OLED preta super fraca), visualizador de energia em tempo real e checklist rapido para **POCO / Xiaomi HyperOS**.

---

## Como gerar o `.apk`

Cada push na `main` compila o app no GitHub Actions e publica o **`DespertarREM.apk`** na aba **Releases**. Abra essa aba no celular, baixe e instale.

Para que uma versao nova instale por cima da antiga, cadastre uma chave fixa em *Settings > Secrets and variables > Actions*: `KEYSTORE_BASE64` (keystore em base64, alias `despertarrem`) e `KEYSTORE_PASSWORD`. Sem isso, cada build usa uma chave descartavel.

### Opcao alternativa: Android Studio no PC
1. Abra o Android Studio -> **Open** -> selecione a pasta `DespertarREM`.
2. Aguarde o Gradle sincronizar (SDK API 35 / JDK 17).
3. Clique em **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
4. O arquivo sai em `app/build/outputs/apk/debug/app-debug.apk`.

---

## Configuracao obrigatoria para funcionar de madrugada (POCO F7 Pro / HyperOS)

O card **Rodar de madrugada**, dentro do app, guia estes passos e mostra o que falta:

1. Conceda **Microfone** e **Notificacoes** na primeira abertura.
2. Toque em **Liberar Bateria** e em **Tela Cheia Bloq.** (Android 14+).
3. Toque em **Abrir configs do app** e marque *Economia de bateria > Sem restricoes*; ative o **Inicio automatico**, se aparecer.
4. Depois de **INICIAR MONITORAMENTO**, abra os Recentes, segure no card do app e toque no **cadeado**.

Deixe o celular proximo ao travesseiro (preferencialmente no carregador) e bloqueie a tela normalmente.

---

## Aviso importante
Este aplicativo e um prototipo experimental para auxiliar a quebrar episodios de paralisia do sono por gatilho voluntario de respiracao. Nao substitui avaliacao medica caso os episodios sejam frequentes ou venham acompanhados de ronco forte, engasgos ou sonolencia diurna excessiva.
