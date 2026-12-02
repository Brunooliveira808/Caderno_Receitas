# TASK 21: Correção de Visibilidade de Erros e Toasts sobre Modais

## 📌 Contexto & Objetivo
Quando o usuário abre o modal de adicionar receita (`#modal-add`) e envia um áudio (ou texto) que não contém nenhuma receita válida, a IA retorna um erro que dispara `showToast(..., 'error')`. Porém, o pop-up de erro aparece **atrás da camada escura e borrada** do modal (`bg-black/50 backdrop-blur-sm`), ficando praticamente invisível. Para o usuário, parece que o envio simplesmente não funcionou e não houve nenhum retorno.

**Causa raiz identificada:**
Em `ChefBot_Telegram/src/main/resources/static/index.html`:
- `#toast-container` (linha 97) possui `z-50`.
- Os modais (`#modal-details`, `#modal-add`, `#modal-edit`, `#modal-auth`) também possuem `z-50`, mas estão declarados **depois** no DOM, ficando acima do `#toast-container` na ordem de empilhamento (stacking order).

O objetivo desta task é garantir que **todo erro ou notificação apareça diretamente na frente do usuário**, acima de qualquer modal aberto, e que erros no modal de adicionar receita também tenham feedback inline claro.

---

## 🛠️ Especificações Técnicas

### 1. Camada Superior Garantida para o `#toast-container`
Arquivo alvo: `ChefBot_Telegram/src/main/resources/static/index.html`

- Garantir que `#toast-container` tenha um `z-index` estritamente maior que qualquer modal da aplicação (ex: classe dedicada `.toast-layer { z-index: 9999; }` no `<style>` e/ou `z-[9999]` no elemento `#toast-container`).
- Isso garante que qualquer Toast (erro, sucesso, info) disparado com `#modal-add`, `#modal-edit`, `#modal-details` ou `#modal-auth` aberto seja exibido **por cima** do backdrop borrado, nítido e legível.

### 2. Caixa de Erro Inline no Modal de Adicionar Receita (`#modal-add`)
- Adicionar um container de erro dedicado `#add-error-msg` dentro de `#modal-add` (seguindo o mesmo padrão visual de `#auth-error-msg`: fundo `bg-red-50`, texto `text-red-600`, borda `border-red-200`, ícone de alerta `alert-circle`), posicionado de forma bem visível dentro do modal.
- Em `sendAudioRecipe()` e `sendTextRecipe()`:
  - Limpar `#add-error-msg` no início do envio.
  - Em caso de resposta HTTP de erro (`!res.ok`) ou erro de rede (`catch`):
    - Extrair com segurança a mensagem do JSON retornado (`data.error || data.message`), tratando também respostas não-JSON para não quebrar no `res.json()`.
    - Exibir a mensagem tanto no **Toast flutuante (agora por cima do modal)** quanto no **alerta inline `#add-error-msg`** dentro do modal, garantindo visibilidade imediata mesmo após o Toast desaparecer.
- Limpar `#add-error-msg` automaticamente ao:
  - Abrir ou fechar o modal (`openAddModal`, `closeAddModal`).
  - Alternar entre abas Áudio e Texto (`setAddMode`).
  - Iniciar uma nova gravação (`toggleAudioRecording`).

---

## ✅ Critérios de Aceite
- [x] O `#toast-container` renderiza sempre acima de todos os modais e seus backdrops (`z-index: 9999 > z-50`).
- [x] Ao enviar um áudio sem receita (ou erro retornado pela IA), o Toast de erro aparece nítido na frente do modal, nunca atrás da tela borrada.
- [x] O erro também é exibido em uma caixa inline clara (`#add-error-msg`) dentro do modal `#modal-add` e desaparece ao tentar novamente, trocar de aba ou fechar o modal.
- [x] Respostas de erro não-JSON não quebram o tratamento de erro em `sendAudioRecipe` e `sendTextRecipe`.
- [x] A suíte de testes `./gradlew test` continua passando com 100% de sucesso (`BUILD SUCCESSFUL`).

---

## 🧪 Como Testar e Ter Certeza que Funciona
1. Executar `./gradlew test` dentro de `ChefBot_Telegram/` e confirmar `BUILD SUCCESSFUL`.
2. Verificar em `index.html` que `#toast-container` possui `z-index` superior ao de todos os modais (`z-50`) e que `#add-error-msg` é exibido e limpo nos fluxos de áudio e texto.
3. (Opcional manual no navegador) Abrir `#modal-add`, gravar um áudio sem receita (ex: silêncio ou frase aleatória) e clicar em "Extrair Receita com IA": confirmar que o alerta de erro aparece nitidamente na frente do modal.
