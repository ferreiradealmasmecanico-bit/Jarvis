# Jarvins para Android

O projeto gera o APK de depuração do Jarvins 3.2 pelo GitHub Actions. Para instruções de uso e instalação, consulte [`LEIA-ME.txt`](LEIA-ME.txt).

O build usa a assinatura debug padrão do Android e não exige keystore personalizado nem secrets de assinatura.

## Baixar o APK pelo celular

- **Actions:** abra a execução mais recente de **Gerar APK do Jarvins** e baixe o artefato **Jarvins-APK**.
- **Releases:** abra a release **latest** e baixe diretamente o arquivo `Jarvins-<versão>-<execução>.apk`.

O workflow também atualiza a release `latest`. Como o runner do GitHub pode gerar uma chave debug diferente em cada execução, talvez seja necessário desinstalar a versão anterior antes de instalar uma nova; isso remove os dados locais do app.
