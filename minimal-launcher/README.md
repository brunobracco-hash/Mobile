# Minimal — launcher de digitar

Tela inicial para Android no estilo "celular minimalista": fundo preto, só texto,
nenhum ícone. A tela mostra o relógio e os seus apps favoritos; qualquer outro app
só abre se você digitar o nome.

## Como usar

| Quero… | Faço… |
| --- | --- |
| Abrir um app | Toco em **buscar app**, digito parte do nome e toco no resultado (ou aperto *Enter* para abrir o primeiro) |
| Fixar um app na tela inicial | Busco o app, **toco e seguro** e escolho *Adicionar à tela inicial* |
| Tirar ou reordenar um favorito | Toco e seguro o favorito: *Tirar*, *Mover para cima/baixo* |
| Voltar ao launcher normal por um tempo | Digito **`pausa`** (30 min), **`pausa 10`** (10 min) ou **`pausa 2h`** |
| Encerrar a pausa antes da hora | Abro o app **Minimal** pela gaveta de apps do launcher normal |
| Esconder um app por 30 min | Toco e seguro o app e escolho *Esconder por 30 min*: some da tela inicial e da busca, e volta sozinho |
| Bloquear tudo por um tempo | Digito **`bloquear 20 min`** (ou `bloquear 1h`; padrão 30 min, máximo 12 h): só ligações, telefone e alarmes funcionam até o fim, sem como desfazer antes — nem com `pausa` |
| Desativar de vez | Digito **`desativar`** e escolho outro app de tela inicial |
| Ver os alarmes | Toco no relógio |
| Ver o tempo de tela de hoje | Olho o círculo no canto direito, ao lado do relógio. Na primeira vez toco nele e permito o **Acesso ao uso** ao Minimal. Conta o tempo com a tela acesa e desbloqueada, lido do registro do próprio Android, e zera à meia-noite |
| Silenciar todas as notificações | Toco em **🔔 só favoritos** (à esquerda, acima da busca): vira **🔕 tudo silenciado** e nenhuma notificação passa, nem dos favoritos — só ligações e alarmes. Tocar de novo volta ao normal |
| Fechar os apps abertos | Toco em **fechar apps** (no canto direito, acima da busca) ou digito **`fechar`**: abre a tela de recentes do Android, liberada; fecho os apps (ou *Fechar todos*). Tocar num app ali não o abre: volta ao Minimal |
| Abrir notificações e ajustes rápidos (Wi-Fi, brilho) | Deslizo o dedo para baixo em qualquer lugar da tela |
| Ver o clima | Toco na linha "clima" abaixo da data e permito a localização; tocando de novo vejo a previsão por hora e dos próximos dias |
| Ver o clima de outras cidades | Na janela do clima aparecem Campinas, São Paulo e São João da Boa Vista; **+ adicionar cidade** inclui outra, e tocar e segurar tira da lista |
| Usar o clima de uma cidade fixa | Digito **`clima Curitiba`** (ou outra cidade); **`clima`** sozinho volta para a localização do celular |
| Bloquear o botão de apps recentes (\|\|\|) | Toco no aviso em branco acima da busca e ligo *Minimal: bloquear apps recentes* na Acessibilidade |
| Receber só notificações dos favoritos | Toco no aviso em branco e permito o acesso do Minimal às notificações |

A busca ignora acentos e maiúsculas ("cal" acha "Calculadora" e "Calendário").

### Como a pausa funciona

O Minimal continua sendo a tela inicial do Android, mas durante a pausa repassa
cada toque no botão *início* para o launcher que veio com o celular. Quando o
prazo acaba, o próximo *início* já cai de novo no Minimal — não é preciso
lembrar de reativar.

### Bloqueios

- **Apps recentes:** um serviço de acessibilidade vê quando a tela de apps recentes
  abre e aperta *início* na hora, voltando ao Minimal. Ele não lê o conteúdo de
  nenhuma tela.
- **Notificações:** só passam as dos apps fixados na tela inicial; as outras são
  escondidas assim que chegam (a primeira de cada uma pode piscar por um instante
  ou tocar o som antes de sumir). Ligações, alarmes, o app de telefone, o sistema e
  notificações fixas (música, GPS) sempre passam. As escondidas ficam "adiadas"
  pelo Android, e não apagadas: assim o app não manda a mesma notificação de novo
  a cada segundo, o que fazia a tela acender e apagar sem parar. Elas só voltam
  depois de 30 dias ou se o celular reiniciar (e aí são escondidas de novo).

- **Ao apagar a tela:** o mesmo serviço de acessibilidade traz o Minimal para a
  frente assim que a tela apaga, então o celular desbloqueia nele, e não no último
  app aberto. Durante ligações (inclusive de WhatsApp) isso não acontece, para não
  tirar a tela da ligação quando o sensor de proximidade apaga a tela.

Os dois bloqueios ficam desligados durante a `pausa` e sempre que o Minimal não for
a tela inicial.

No Android 13 ou mais novo, um app instalado por APK baixado tem esses dois ajustes
travados ("configuração restrita"). Para liberar: *Configurações → Apps → Minimal →
menu ⋮ → Permitir configurações restritas*, e então ligar de novo.

## Instalar

1. Abra, no navegador do celular, a página **Releases** deste repositório no GitHub
   e baixe `minimal-launcher.apk` da versão *Minimal Launcher (última versão)*.
2. Abra o arquivo baixado e permita a instalação de "fontes desconhecidas" quando o
   Android pedir.
3. Abra o **Minimal**. Na primeira vez ele pede para virar a tela inicial do
   celular: escolha **Minimal** (e *Sempre*, se o Android perguntar).
   Enquanto ele não for a tela inicial, aparece um aviso em branco acima da busca;
   toque nele para tentar de novo. (Caminho manual: *Configurações → Apps →
   Apps padrão → App de tela inicial*.)

Isso é o que faz o Minimal "prender" o celular: o botão *início* e o gesto de
voltar para a tela inicial passam a abrir o Minimal, de dentro de qualquer app.

Requer Android 8 ou mais novo.

## Build

O APK é montado pelo GitHub Actions (`.github/workflows/minimal-launcher.yml`) a cada
push que mexe nesta pasta. Para montar localmente, com o SDK do Android instalado:

```
cd minimal-launcher
gradle assembleRelease
```

O APK é assinado com `minimal.keystore`, que fica no repositório de propósito: assim
toda versão nova instala por cima da anterior sem perder os favoritos. É uma chave
só deste app pessoal — não use para mais nada.
