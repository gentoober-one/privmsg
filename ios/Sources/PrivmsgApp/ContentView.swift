import SwiftUI

struct ContentView: View {
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Label {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("Versão para iOS em desenvolvimento")
                                .font(.headline)
                            Text("O aplicativo ainda não cria perfis nem envia mensagens. Não use esta versão para informações privadas.")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    } icon: {
                        Image(systemName: "exclamationmark.shield")
                            .foregroundStyle(.orange)
                    }
                }

                Section("Conversas") {
                    Label("Nenhuma conversa disponível", systemImage: "bubble.left.and.bubble.right")
                        .foregroundStyle(.secondary)
                    Text("Convites e conversas serão habilitados após a integração e os testes de segurança.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("Etapas planejadas") {
                    UnavailableStep(title: "Criar perfil privado", symbol: "person.crop.circle.badge.plus")
                    UnavailableStep(title: "Criar ou aceitar convite", symbol: "envelope.badge")
                    UnavailableStep(title: "Confirmar contato e conversar", symbol: "checkmark.shield")
                }

                Section("Estado da integração") {
                    IntegrationStatus(name: "Tor e serviços onion", status: "Indisponível")
                    IntegrationStatus(name: "GnuPG e verificação de chaves", status: "Indisponível")
                } footer: {
                    Text("Nenhuma conexão é feita por esta interface. A comunicação depende de integrações que ainda precisam ser implementadas e testadas.")
                }
            }
            .navigationTitle("Privmsg")
        }
    }
}

private struct UnavailableStep: View {
    let title: String
    let symbol: String

    var body: some View {
        HStack {
            Label(title, systemImage: symbol)
            Spacer()
            Text("Indisponível")
                .font(.caption)
                .foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}

private struct IntegrationStatus: View {
    let name: String
    let status: String

    var body: some View {
        HStack {
            Text(name)
            Spacer()
            Text(status)
                .foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}
