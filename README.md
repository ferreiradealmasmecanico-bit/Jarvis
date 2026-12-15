# Jarvins para Android

O projeto gera o APK de depuração do Jarvins pelo GitHub Actions. Para instruções de uso e instalação, consulte [`LEIA-ME.txt`](LEIA-ME.txt).

Antes da primeira execução, configure o secret `ANDROID_DEBUG_KEYSTORE_BASE64` em **Settings → Secrets and variables → Actions**. O valor precisa ser o conteúdo Base64 de `app/debug.keystore`; a chave não é versionada.

## Baixar o APK pelo celular

- **Actions:** abra a execução mais recente de **Gerar APK do Jarvins** e baixe o artefato **Jarvins-APK**.
- **Releases:** abra a release **latest** e baixe diretamente o arquivo `Jarvins-<versão>-<execução>.apk`.

O APK é assinado sempre com a mesma chave. Por segurança, ela não fica versionada: o workflow a restaura do secret `ANDROID_DEBUG_KEYSTORE_BASE64` do GitHub Actions.
