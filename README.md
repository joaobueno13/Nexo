# Nexo

Explorador de arquivos para Android, simples e em português. Copia, move, compacta e extrai em segundo plano, com cuidado para não perder nem sobrescrever nada. Não usa internet, não tem anúncios e não coleta dados.

## Sobre o projeto

- **Feito quase 100% com IA.** O código, os testes e os textos foram escritos pelo Claude, da Anthropic. Eu decidi o que o app deveria fazer e testei no meu celular.
- **Feito para uso pessoal.** Publiquei porque pode ajudar outras pessoas.
- **Testado em um só celular,** além de emuladores com Android 11 e 17. Pode falhar em outros aparelhos; veja os [limites](#limites) e mantenha cópias do que for importante.
- **Sem promessa de continuação.** Você pode [relatar erros](#relatar-erros), mas não é certo que eles serão corrigidos nem que o app continuará sendo desenvolvido. A licença permite que você faça a sua própria versão.

## Instalar

Precisa de Android 11 ou mais novo.

1. Baixe o `.apk` da [versão mais nova](https://github.com/joaobueno13/Nexo/releases/latest) e abra no celular.
2. Se o Android pedir, permita instalar apps dessa fonte.
3. Ao abrir, ative o **acesso a todos os arquivos**. Sem ele, o Android não deixa um explorador mostrar as pastas do aparelho.

## Usar

- **Duas abas:** cada uma tem a sua pasta. Arraste a tela para o lado para trocar; os dois pontos embaixo mostram em qual você está.
- **Selecionar:** toque e segure um item. As ações aparecem embaixo, e o resto fica no **⋮** ao lado delas.
- **Copiar ou mover:** selecione os itens, toque em copiar ou mover, vá até a outra pasta ou aba e toque em **Colar aqui**.
- **Menu ☰:** armazenamento interno e cartão SD, com o espaço livre, além de Downloads, imagens, músicas, vídeos, documentos, APKs e a lixeira.
- **Menu ⋮:** lista ou grade, filtro por tipo de arquivo, ordenação, arquivos ocultos e aparência.
- **Caminho:** toque em qualquer parte dele para voltar àquela pasta.
- **Operações longas:** pode apagar a tela ou trocar de app; o progresso e o botão de cancelar ficam na notificação.

| Recurso | O que faz |
|---|---|
| Lixeira | Recebe o que você exclui, até você restaurar ou esvaziar |
| Busca | Procura pelo nome na pasta atual e nas subpastas, sem diferenciar acentos |
| Imagens, músicas, vídeos, documentos e APKs | Junta os arquivos de todas as pastas, pelo índice que o Android já mantém |
| Filtro | Mostra só um tipo de arquivo na aba; as pastas continuam visíveis |
| Ordenação | Por nome, data, tamanho ou tipo; mostra ou esconde os arquivos ocultos |
| Lista ou grade | Com miniaturas de fotos e vídeos |
| Aparência | Tema escuro, claro ou igual ao do sistema, e seis cores de destaque |
| Editor de texto | Abre `.txt`, `.md`, `.json`, `.csv` e parecidos, e recupera o rascunho se o app for fechado |
| Renomear em lote | Troca um trecho, acrescenta texto ou numera, com prévia |
| Propriedades | Tamanho total e quantidade de itens das pastas |

**Arquivos compactados**

| Formato | Extrair | Criar |
|---|---|---|
| ZIP | Sim, com ou sem senha | Sim, com senha opcional |
| 7Z | Sim, com ou sem senha | Sim, sem senha |
| TAR.GZ | Sim | Sim |
| TAR, TAR.BZ2, TAR.XZ, GZ, BZ2, XZ | Sim | Não |
| RAR, inclusive em partes | Sim, com ou sem senha | Não |

## Segurança dos arquivos

- Nada é sobrescrito sem perguntar: você escolhe substituir, pular ou manter ambos. O arquivo substituído vai para a lixeira.
- Cada cópia é gravada em um arquivo provisório, que só recebe o nome final quando termina.
- Ao mover entre o aparelho e o cartão, a cópia é conferida antes de o original ser apagado.
- Se você cancelar ou o Android fechar o app no meio, os provisórios são apagados e o app avisa.

## Limites

- Não abre `Android/data` nem `Android/obb`, bloqueados pelo Android, e não acessa pendrive, nuvem ou rede.
- Não instala APKs.
- Nas coleções do menu ☰ não dá para selecionar. Mostre o arquivo na pasta dele: ele já chega selecionado.
- As coleções não mostram o que está em pastas ocultas. Fotos, músicas, vídeos e documentos em pastas com `.nomedia` também ficam de fora.
- Não abre arquivos 7z do tipo PPMd nem arquivos Zstandard; o app avisa quando encontra um.
- O editor aceita arquivos de até 1 MB e linhas de até 100 mil caracteres.
- Renomear em lote não tem "Desfazer". Confira a prévia.
- Copiar milhares de arquivos pequenos é mais lento que copiar um grande, porque cada um passa pelas proteções acima.
- A lixeira ocupa espaço até ser esvaziada. Ela fica na pasta oculta `.NexoLixeira` e continua no aparelho se você desinstalar o app.

## Relatar erros

[Abra uma *issue*](https://github.com/joaobueno13/Nexo/issues/new) com o que você fez, a mensagem que apareceu, a versão do app, o aparelho e a versão do Android. Antes de enviar uma captura de tela, esconda nomes de arquivos pessoais.

## Compilar

Ferramentas: JDK 17 e Android SDK 37. As variáveis `JAVA_HOME` e `ANDROID_HOME` precisam apontar para eles.

```
./gradlew testDebugUnitTest assembleDebug
```

| Pasta | O que é |
|---|---|
| `app/` | o app, em Kotlin e Jetpack Compose |
| `medicao/` | medição de desempenho e geração do Baseline Profile; não entra no app |

### APK de lançamento

O projeto não guarda chave nem senha. Os comandos são para o PowerShell, na raiz do projeto.

Criar a chave, uma única vez. Guarde cópias dela e da senha: sem as duas, não dá para atualizar o app de quem já instalou.

```powershell
& "$env:JAVA_HOME\bin\keytool.exe" -genkeypair -keystore nexo.jks -alias nexo -keyalg RSA -keysize 4096 -validity 18250 -dname "CN=Nexo"
```

Criar o arquivo `keystore.properties`, que o Git ignora:

```properties
storeFile=nexo.jks
keyAlias=nexo
password=a senha da chave
```

Gerar o APK já assinado, em `app/build/outputs/apk/release/`:

```powershell
.\gradlew.bat assembleRelease
```

## Bibliotecas

| Biblioteca | Uso | Licença |
|---|---|---|
| [Jetpack Compose](https://developer.android.com/jetpack/androidx/releases/compose) e AndroidX | Interface | Apache 2.0 |
| [Kotlin](https://github.com/JetBrains/kotlin) e [coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Linguagem e tarefas | Apache 2.0 |
| [zip4j](https://github.com/srikanth-lingala/zip4j) | ZIP | Apache 2.0 |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | 7Z, TAR, GZ e BZ2 | Apache 2.0 |
| [XZ for Java](https://tukaani.org/xz/java.html) | XZ e LZMA | 0BSD |
| [junrar](https://github.com/junrar/junrar) | Extração de RAR | [UnRar](https://github.com/junrar/junrar/blob/master/LICENSE) |

O código da junrar vem do UnRAR e **não pode ser usado para desenvolver um compactador compatível com RAR (WinRAR)**. Por isso o Nexo só extrai esse formato.

## Licença

[MIT](LICENSE), só para o código deste projeto; as bibliotecas acima mantêm as próprias licenças. O app é fornecido como está, sem garantia.
