# Home3D

Projeto demonstrativo de uma tela inicial 3D para Android TV, feito em Kotlin com Views e OpenGL ES. A interface usa navegação por controle remoto, painéis em perspectiva, um cenário original de ilustração sintética e informações opcionais de clima e reprodução de mídia.

## O que inclui

- Oito painéis navegáveis por setas e OK, com atalhos para aplicativos compatíveis e seletores de apps/categorias disponíveis no aparelho.
- Cenário de mar e embarcação estilizada com variação de céu por horário, nuvens, chuva e luzes; o clima pode ser consultado pela Open-Meteo.
- Cartão de música e comandos de mídia usando uma sessão Spotify já ativa no aparelho, quando o acesso opcional a notificações é concedido.
- Serviço de protetor de tela Android opcional e integração opcional para abrir Home3D ao retornar à tela inicial em dispositivos compatíveis.
- Código e arte sintética incluídos. Não há capas de álbum ou capturas de tela no repositório.

## Requisitos e build reproduzível

- Android Studio/SDK com plataforma Android 35 e Build Tools correspondentes.
- JDK 17.
- O Gradle Wrapper do projeto baixa Gradle 9.8.0; o build usa Android Gradle Plugin 9.4.1.

Configure `ANDROID_HOME` (ou `ANDROID_SDK_ROOT`) e `JAVA_HOME` no ambiente local. No Windows PowerShell:

```powershell
./gradlew.bat testDebugUnitTest lintDebug assembleDebug
```

Em macOS/Linux:

```sh
./gradlew testDebugUnitTest lintDebug assembleDebug
```

O APK de depuração é criado em `app/build/outputs/apk/debug/app-debug.apk`. Para instalar em um dispositivo conectado e compatível:

```sh
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

O app declara o papel HOME, mas a instalação não escolhe nem substitui automaticamente o launcher atual. Se o sistema oferecer uma escolha, selecione Home3D apenas se quiser testá-la como tela inicial.

## Controles

Use setas para mover o foco e OK/Enter para abrir um painel ou seletor. Voltar fecha o seletor. A disponibilidade dos destinos depende dos apps e recursos que o aparelho expõe. O cenário anima enquanto a tela está visível; o Android pode limitar animações ou reprodução em segundo plano conforme o dispositivo e suas configurações.

## Clima e privacidade

A cidade inicial é Belo Horizonte; é possível pesquisar outra cidade pela cápsula de clima. A consulta usa HTTPS com a API e o serviço de geocodificação Open-Meteo, sem chave. O texto pesquisado e as coordenadas escolhidas são enviados ao serviço, que também recebe o IP da conexão. A atualização é feita enquanto a interface está em uso; em falhas, o último resultado pode continuar visível como desatualizado. O projeto não usa GPS nem localização por IP. Consulte os termos atuais da Open-Meteo e a atribuição CC BY 4.0 antes de redistribuir ou usar comercialmente os dados.

## Spotify e acessos opcionais

A integração de música não exige login nem chave da Home3D. Para exibir faixa, artista, arte fornecida pela sessão e oferecer comandos anterior/tocar/próxima, o Android precisa autorizar **Acesso a notificações**. Esse é um acesso amplo do sistema; o recurso só é necessário para a integração de mídia e pode permanecer desligado. Sem ele, o app continua utilizável e mostra o estado sem acesso. A Home3D não baixa capas de álbum nem guarda a faixa ou sua imagem.

O serviço de acessibilidade opcional observa a abertura da tela inicial para encaminhar o usuário à Home3D em aparelhos onde essa opção funciona. Ele não lê o conteúdo da tela nem captura teclas. O reconhecedor de voz só é acionado após escolha explícita do item de voz; a Home3D não mantém o microfone ativo. O protetor de tela também só funciona se for escolhido nas configurações do Android. Nenhuma dessas opções é habilitada automaticamente na instalação.

## Compatibilidade e limites

O projeto requer Android 12 (API 31) ou posterior. Destinos, comandos de mídia, launcher e serviços opcionais variam de acordo com a versão do Android, fabricante e apps instalados. Testes automatizados verificam partes da navegação e dos modelos; não substituem validação visual, de acessibilidade ou de comportamento em cada aparelho. Não há alegação de desempenho ou compatibilidade universal.

## Reverter e remover

Se Home3D for definida manualmente como launcher ou protetor de tela, escolha novamente a opção anterior nas configurações do Android para reverter. Desative o acesso a notificações e o serviço de acessibilidade nas configurações do sistema quando não forem mais necessários. Para remover o app:

```sh
adb uninstall br.com.kakatecnologias.home3d
```

## Conteúdo compartilhado

Esta publicação contém código-fonte, testes, configuração de build, wrapper Gradle e ilustrações sintéticas criadas para esta distribuição. Backups, APKs, evidências, capturas, dados de aparelho e notas privadas de integração permanecem locais. O repositório não declara licença de código ou de terceiros.
