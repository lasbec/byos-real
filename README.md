# ByosReal

ByosReal is a mobile photo-sharing app project built around spontaneous photo check-ins. Its bring-your-own-server
model lets users choose which compatible server the app connects to. Server operators can self-host the reference
backend, and developers can implement the public interface independently.

| Component | Purpose |
| --- | --- |
| [API specification](api/README.md) | Defines the contract clients and servers implement. |
| [Reference backend](server/README.md) | Implements the contract for self-hosting. |
| [Mobile app](app/README.md) | Connects to a compatible server configured by the user. |

The repository currently contains the project structure and documentation. The API contract, backend, and mobile
client are pending implementation.

See [Repository Guidelines](AGENTS.md) for contribution guidance.
