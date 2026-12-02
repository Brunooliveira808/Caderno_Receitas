# TASK 22: Botão de Visualizar/Ocultar Senha no Login e Cadastro

## 📌 Contexto & Objetivo
Atualmente, no modal de autenticação (`#modal-auth`), os campos de senha (`#auth-password` no Login, Cadastro e Redefinição de Senha, e `#auth-confirm-password` no Cadastro e Redefinição) possuem apenas `type="password"` fixo, sem opção para o usuário conferir o que digitou.

O objetivo desta task é adicionar um botão intuitivo de **mostrar/ocultar senha (ícone de olho)** em todos os campos de senha das abas de Login, Cadastro e Redefinição de Senha.

---

## 🛠️ Especificações Técnicas

### 1. Markup dos Campos de Senha (`#modal-auth`)
Arquivo alvo: `ChefBot_Telegram/src/main/resources/static/index.html`

- Envolver o input `#auth-password` em um `<div class="relative">` e adicionar padding à direita (`pr-11`) no input para evitar sobreposição do texto com o botão.
- Adicionar dentro desse wrapper um botão `type="button"` posicionado à direita (`absolute right-3 top-1/2 -translate-y-1/2 text-neutral-400 hover:text-neutral-700 p-1`):
  - Ícone inicial: `<i data-lucide="eye" class="w-4 h-4"></i>`.
  - Atributos de acessibilidade: `aria-label="Mostrar senha"`, `title="Mostrar senha"`.
  - Ação: `onclick="togglePasswordVisibility('auth-password', this)"`.
- Aplicar exatamente o mesmo padrão ao campo `#auth-confirm-password` (exibido no Cadastro e na Redefinição de Senha), com `onclick="togglePasswordVisibility('auth-confirm-password', this)"`.

### 2. Lógica JavaScript (`togglePasswordVisibility` e Reset Seguro)
- Implementar `togglePasswordVisibility(inputId, btn)`:
  - Alterna `input.type` entre `'password'` e `'text'`.
  - Atualiza o ícone interno do botão entre `eye` (quando oculto) e `eye-off` (quando visível) e chama `safeCreateIcons()`.
  - Atualiza `aria-label` e `title` entre `"Mostrar senha"` e `"Ocultar senha"`.
- Implementar `resetPasswordVisibility()` e invocá-la em:
  - `setAuthMode(mode)` (ao alternar entre Login, Cadastro, Esqueci Senha e Redefinir Senha).
  - `openAuthModal()` e `closeAuthModal()`.
  - Garante que os campos sempre retornem para `type="password"` (ocultos) com ícone `eye` ao mudar de tela ou fechar o modal.

---

## ✅ Critérios de Aceite
- [x] Na aba de **Login**, o campo "Senha" possui botão de olho que alterna corretamente entre mostrar e ocultar a senha.
- [x] Na aba de **Cadastro** (e Redefinição de Senha), ambos os campos ("Senha" e "Confirme sua Senha") possuem botões de olho independentes e funcionais.
- [x] O ícone alterna corretamente entre `eye` e `eye-off` e não dispara o submit do formulário (`type="button"`).
- [x] Ao trocar entre Login/Cadastro ou fechar o modal, a visibilidade das senhas volta automaticamente para oculta (`type="password"`).
- [x] A suíte de testes `./gradlew test` continua passando com 100% de sucesso (`BUILD SUCCESSFUL`).

---

## 🧪 Como Testar e Ter Certeza que Funciona
1. Executar `./gradlew test` dentro de `ChefBot_Telegram/` e confirmar `BUILD SUCCESSFUL`.
2. Verificar no código HTML/JS os botões em `#auth-password` e `#auth-confirm-password`, a função `togglePasswordVisibility` e o reset em `setAuthMode`/`closeAuthModal`.
3. (Opcional manual no navegador) Abrir Login, digitar senha e clicar no olho; alternar para Cadastro, digitar nos dois campos de senha e testar ambos os botões de olho.
