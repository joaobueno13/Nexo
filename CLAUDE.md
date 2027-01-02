# CLAUDE.md: Nexo, explorador de arquivos para Android

## 1. Contexto

**Nexo** é um explorador de arquivos Android para **uso pessoal** (APK instalado manualmente, sem Play Store). Todo o código será escrito por IA. O dono do projeto supervisiona e aprova as alterações.

**Prioridades, em ordem:**

1. Segurança dos dados (nunca perder nem corromper arquivos)
2. Consumo mínimo de bateria
3. Desempenho
4. UI simples e funcional
5. Compatibilidade com muitos tipos de arquivo

- **Nome do app:** Nexo
- **Repositório:** https://github.com/joaobueno13/Nexo

## 2. Como trabalhar

- Responder em português.
- Antes de alterar código, explicar o plano em poucas linhas e **esperar aprovação**.
- Uma funcionalidade por vez. Ao terminar: compilar, rodar os testes e dizer como testar no celular.
- Só afirmar que algo funciona depois de executar. Se não deu para testar, dizer isso.
- Um commit por funcionalidade concluída.
- Antes de adicionar uma dependência, justificar, informar a licença e o impacto no tamanho do APK.
- Conferir na documentação atual as APIs do Android e as versões das bibliotecas.

## 3. Stack

- Kotlin, Jetpack Compose, Coroutines e Flow
- Gradle com Kotlin DSL e version catalog
- `minSdk 30` (Android 11); `targetSdk` na versão estável mais recente
- `java.nio.file` e `FileChannel` para arquivos
- zip4j (ZIP, inclusive com senha)
- Apache Commons Compress com XZ (7z, TAR, GZ, BZ2, XZ)
- junrar 8 (RAR até a versão 7, somente extração; a licença proíbe usá-la para criar RAR)
- Miniaturas pelo `ThumbnailUtils` do Android, com cache em memória
- Sem analytics, anúncios ou permissão de internet

**Arquitetura:** um módulo `app`, MVVM, com pacotes `ui/`, `domain/`, `data/` e `operations/`. Todo acesso a arquivos passa por uma interface de repositório. Toda compactação passa por uma interface `ArchiveHandler`, para permitir trocar a biblioteca.

## 4. Funcionalidades

### Navegação

- Duas abas independentes, cada uma com pasta, histórico, seleção e rolagem próprios; a troca é arrastando a tela para o lado, com dois indicadores embaixo (referência: Solid Explorer)
- Caminho clicável (*breadcrumb*): cada segmento abre a pasta correspondente
- Armazenamento interno e cartão SD
- Ordenar por nome, data, tamanho e tipo; mostrar ou ocultar arquivos ocultos

### Interface (referências: Solid Explorer e File Explorer+)

- Topo: menu ☰, nome da pasta, busca e menu ⋮, com o caminho clicável logo abaixo
- Ao selecionar: contagem e "selecionar tudo" no topo; ações em uma barra embaixo
- Menu ☰: armazenamentos com espaço livre, Downloads, fotos, músicas, vídeos, documentos, aplicativos e lixeira
- Menu ⋮: visualização, filtro por tipo de arquivo, ordenação, ocultos e aparência
- Temas escuro (padrão), claro e do sistema; cor de destaque configurável, por padrão o azul da logo (`#1F3A5F`), com um tom mais claro em textos e ícones sobre fundo escuro
- Não mostrar a quantidade de itens de cada pasta na lista: exigiria ler todas as subpastas

### Operações

- Criar, renomear, copiar, mover, excluir
- Seleção múltipla e renomeação em lote
- Compactar e descompactar
- Compartilhar, "abrir com", propriedades
- Busca na pasta atual e subpastas, cancelável
- Editor de texto simples (ler e escrever), com limite de tamanho

## 5. Segurança dos arquivos (regras obrigatórias)

- Nunca sobrescrever sem perguntar: substituir, pular ou manter ambos.
- Copiar para um arquivo temporário `.part` e renomear só no final.
- Mover no mesmo volume: renomear. Entre volumes: copiar, verificar e só então apagar a origem.
- Exclusão vai para a lixeira por padrão. Exclusão permanente exige confirmação.
- Bloquear copiar ou mover uma pasta para dentro dela mesma.
- Na extração, rejeitar entradas que saiam da pasta de destino (*Zip Slip*) e checar o espaço livre.
- Não seguir links simbólicos ao excluir.
- Em erro ou cancelamento, remover os `.part` e informar o que foi e o que não foi concluído.

## 6. Segundo plano

- Operações longas rodam em um Foreground Service (`dataSync`), iniciado por ação do usuário, com notificação, progresso e cancelar.
- A operação não pode depender da Activity nem do ViewModel.
- Tratar `onTimeout` (limite de 6 h em 24 h no Android 15) encerrando com segurança.
- Encerrar o serviço quando a fila esvaziar.
- Se o processo for morto, ao reabrir: limpar temporários e avisar que a operação foi interrompida.

**Permissões:** `MANAGE_EXTERNAL_STORAGE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `POST_NOTIFICATIONS` e `WAKE_LOCK`.

## 7. Bateria e desempenho

- Zero trabalho com o app ocioso: sem indexação, polling ou tarefas periódicas.
- WakeLock parcial só durante operações, sempre liberado em `finally`.
- Nenhum I/O na main thread.
- Uma operação pesada por vez, em fila.
- Atualizar o progresso no máximo cerca de 2 vezes por segundo.
- Tamanho de pasta só sob demanda.
- Miniaturas carregadas apenas para itens visíveis, com cache.
- Fotos, vídeos e arquivos já compactados entram no ZIP em modo *store*.
- `LazyColumn` com `key` estável; release com R8 e Baseline Profile.
- Otimizar com base em medição, não em suposição.

## 8. Etapas

Cada etapa só começa depois que a anterior for testada e aprovada.

- [x] 1. Projeto base, permissão de armazenamento e listagem
- [x] 2. Navegação, caminho clicável e duas abas
- [x] 3. Criar, renomear e lixeira
- [x] 4. Copiar e mover, com fila, serviço e conflitos
- [x] 5. ZIP
- [x] 6. 7z, TAR e extração de RAR
- [x] 7. Busca, ordenação, miniaturas e "abrir com"
- [x] 8. Editor de texto, propriedades e lote
- [x] 9. Medição e ajuste de desempenho e bateria

Versão 1.1, nova interface:

- [x] 10. Temas e cor de destaque
- [x] 11. Abas por gesto, com indicadores embaixo
- [x] 12. Barra de ações embaixo ao selecionar
- [x] 13. Topo novo e menu ☰ com armazenamentos, Downloads e lixeira
- [x] 14. Menu ⋮ com visualização, filtro e ordenação
- [x] 15. Fotos, músicas, vídeos, documentos e aplicativos no menu ☰, pelo índice do Android, consultado só ao abrir
- [x] 16. Medição, README e versão 1.1.0

## 9. Critérios de aceite

- Testes unitários para copiar, mover, excluir, conflitos e extração maliciosa, usando pastas temporárias.
- Uma pasta com 10 mil arquivos abre e rola sem travar.
- Uma cópia grande continua ao trocar de app e ao apagar a tela.
- Cancelar não deixa arquivos parciais nem apaga a origem.

## 10. Fora do escopo na primeira versão

Nuvem, FTP/SMB, USB OTG, root, player ou galeria próprios e acesso a `Android/data` (Shizuku pode ser avaliado depois).
