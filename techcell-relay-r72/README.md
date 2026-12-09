# TECH CELL R72 — Ponte própria experimental

A versão R72 mantém o mesmo pacote Android experimental da R71, o banco local e o pareamento. Não altera a aplicação comercial nem acessa Firebase. A ponte é opcional, desativada inicialmente. Quando ativada, o Caixa usa HTTPS; o Master consulta a fila e executa o protocolo local na interface loopback. O payload usa AES-256-GCM, nonce aleatório de 96 bits e AAD contendo ID e direção da mensagem. A aplicação valida o certificado TLS por meio do Android (sem exceções). Os tokens do servidor são derivados da chave de teste com HMAC-SHA256; esta chave é compartilhada por um único par, não fornece segregação de papéis de produção. Não publique a chave nem use dados reais.

## Infraestrutura necessária
Processo Python 3 permanente, endereço HTTPS acessível nos dois celulares, certificado válido, firewall e limites de conexão. Não serve para hospedagem serverless sem armazenamento compartilhado. Use apenas uma instância e uma loja de teste. A fila é volátil e limitada, com expiração e lease; a fonte de verdade continua sendo o banco local e o UUID da venda. Não é servidor comercial. Nenhuma porta do celular deve ser aberta na internet.

## Configurar o servidor
O administrador gera uma chave aleatória de 32 bytes, ou utiliza a chave de laboratório criada no Master. Forneça-a por canal privado aos dois aparelhos. Derive os tokens de transporte localmente, sem publicar a chave:
    
    python3 -c 'import hmac,hashlib,getpass; k=bytes.fromhex(getpass.getpass("Chave de teste: ")); print("\n".join("TECHCELL_"+r.upper()+"_TOKEN="+hmac.new(k,("techcell-r72:"+r).encode(),hashlib.sha256).hexdigest() for r in ("master","caixa")))'

Configure essas variáveis de ambiente no servidor, PORT, TLS_CERT e TLS_KEY com os caminhos dos certificados. Execute python3 server.py. Nunca grave segredos no GitHub. O servidor recebe somente envelopes criptografados e não precisa da chave de payload. A autorização de cada par é experimental.

## Teste
1. Atualize apenas o aplicativo experimental nos dois celulares e verifique a rede local com a ponte desligada.
2. Ative a ponte no Master, com a URL e a chave privadas.
3. No Caixa já pareado, ative a ponte com os mesmos dados. O teste confirma a identidade do Master original antes de mudar o transporte.
4. Desligue o Wi-Fi do Caixa, use 4G/5G e venda um produto fictício. Confira o UUID e estoque.
5. Interrompa a ponte, faça uma venda fictícia, restabeleça-a e confirme que há uma única venda.
6. Retorne ao modo REDE LOCAL e confira que o pareamento foi preservado.

Não há fallback automático LAN/remoto nesta versão: o canal é escolhido explicitamente. A fila comercial real não é utilizada. Ainda são necessários testes de duplicidade, perda de ACK, segurança, escala e recuperação.
