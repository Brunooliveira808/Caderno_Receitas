# TASK 20: UX de Gravação de Áudio Estilo WhatsApp (Waveform, Timer & Estados do Botão)

## 📌 Contexto & Objetivo
Atualmente, ao abrir o modal de adicionar receita por áudio (`#modal-add`) e tocar no microfone (`#btn-record-audio`), não fica intuitivo para o usuário se a gravação está realmente ativa ou parada: o botão já inicia vermelho e mantém a mesma cor e ícone durante toda a interação, sem retorno visual de captação de voz nem contador de tempo.

O objetivo desta task é tornar a gravação de áudio clara e intuitiva, no estilo do gravador de áudio do WhatsApp:
1. O botão de microfone deve ser vermelho e **mudar claramente de cor e estado visual** ao iniciar e ao parar a gravação.
2. Ao iniciar a gravação, deve aparecer **uma barra de ondas sonoras (waveform) abaixo do microfone** que reage em tempo real ao volume da voz (barras maiores quando fala, mínimas quando em silêncio) acompanhada de um **cronômetro (`MM:SS`)** marcando a duração do áudio.

---

## 🛠️ Especificações Técnicas

### 1. Estados Visuais Claros do Botão de Microfone (`#btn-record-audio`)
Arquivo alvo: `ChefBot_Telegram/src/main/resources/static/index.html`

- **Estado Parado / Pronto para gravar (inicial e após reset):**
  - Botão vermelho (`bg-red-500 hover:bg-red-600 text-white shadow-lg shadow-red-200`).
  - Ícone: `mic` (Lucide).
  - Status (`#record-status`): `"Toque no microfone para começar a gravar"` (ou similar claro).
- **Estado Gravando (ativo):**
  - Muda visivelmente de cor (ex: `bg-neutral-900 hover:bg-neutral-800 text-white` com anel pulsante vermelho `pulse-record` / `ring-4 ring-red-500/30`), diferenciando instantaneamente do estado parado.
  - Troca o ícone para `square` (Stop, em vermelho `text-red-500 fill-red-500`) indicando que clicar novamente **para** a gravação.
  - Status (`#record-status`): `"Gravando... Toque no botão acima para parar"`.
- **Estado Gravação Finalizada (áudio pronto para envio):**
  - Botão volta para o estado vermelho pronto para regravar (`bg-red-500 hover:bg-red-600 text-white`, ícone `mic`, sem `pulse-record`).
  - Status (`#record-status`): exibe a duração gravada e orienta o próximo passo (ex: `"Gravação finalizada (00:18). Ouça abaixo ou clique em Extrair Receita com IA!"`).

### 2. Barra de Áudio Estilo WhatsApp + Cronômetro em Tempo Real
Logo abaixo do botão `#btn-record-audio` (dentro de `#add-mode-audio`), adicionar um container `#audio-recorder-bar` (inicialmente `hidden`):

- **Layout (pill container):**
  - Indicador vermelho pulsante (`w-2.5 h-2.5 rounded-full bg-red-500 animate-pulse`).
  - **Cronômetro (`#record-timer`)** em fonte monoespaçada (`font-mono text-xs font-bold text-neutral-800 tabular-nums`) exibindo `00:00`, atualizado a cada segundo via `setInterval`.
  - **Barras de amplitude (`#audio-waveform`):** ~24 barrinhas verticais (`w-1 rounded-full bg-red-500 transition-[height] duration-75`) centralizadas verticalmente (`items-center h-8`).
- **Análise em tempo real (Web Audio API):**
  - Ao iniciar a gravação com `navigator.mediaDevices.getUserMedia({ audio: true })`:
    - Criar `AudioContext` (com fallback `webkitAudioContext`), `MediaStreamAudioSourceNode` e `AnalyserNode` (`fftSize = 64`, `smoothingTimeConstant = 0.6`).
    - Em loop via `requestAnimationFrame`: ler `getByteFrequencyData` (ou nível RMS em `getByteTimeDomainData`) e calcular a altura de cada barrinha:
      - **Em silêncio:** altura mínima fixa (`4px` / ~12% do container).
      - **Falando:** altura dinâmica proporcional ao volume captado (até `28px` / ~100% do container), criando efeito fluido estilo WhatsApp.
  - Fallback gracioso: se `AudioContext` falhar ou não for suportado, manter o timer funcionando normalmente com barras discretas.

### 3. Limpeza de Recursos (Lifecycle)
- Ao parar a gravação, fechar o modal (`closeAddModal()`), trocar de aba (`setAddMode('text')`) ou resetar (`resetAudioRecording()`):
  - Cancelar `requestAnimationFrame`.
  - Limpar `setInterval` do cronômetro.
  - Fechar `AudioContext` (`audioContext.close()`) e parar todas as tracks do `MediaStream`.
  - Ocultar `#audio-recorder-bar` e restaurar o botão para o estado inicial.

---

## ✅ Critérios de Aceite
- [x] O botão do microfone é vermelho quando parado e muda claramente de cor e ícone (Stop) quando está gravando, voltando ao estado inicial ao parar.
- [x] Ao iniciar a gravação, surge a barrinha estilo WhatsApp abaixo do microfone com cronômetro (`MM:SS`) contando o tempo real.
- [x] As barrinhas aumentam de altura quando o usuário fala e ficam no tamanho mínimo quando em silêncio.
- [x] Parar a gravação, trocar para modo Texto ou fechar o modal encerra corretamente o timer, o `AudioContext` e o microfone.
- [x] A suíte de testes `./gradlew test` continua passando com 100% de sucesso (`BUILD SUCCESSFUL`).

---

## 🧪 Como Testar e Ter Certeza que Funciona
1. Executar `./gradlew test` dentro de `ChefBot_Telegram/` e confirmar `BUILD SUCCESSFUL`.
2. Validar no código/HTML a presença dos elementos `#audio-recorder-bar`, `#record-timer`, `#audio-waveform`, da integração com `AudioContext`/`AnalyserNode` e da limpeza completa no `stop`/`reset`.
3. (Opcional manual no navegador) Abrir o app -> `+` -> Gravar Áudio -> clicar no microfone -> falar e pausar observando as barras, o timer e a mudança de cor/ícone ao iniciar e parar.
