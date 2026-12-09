<!-- Co-authored-by: OpenAI Codex <noreply@openai.com> -->
# ShareMate architecture

```mermaid
flowchart LR
    subgraph android["Android application"]
        ui["Compose screens and navigation"] --> vm["ViewModels"]
        vm --> contracts["Repository interfaces"]
        contracts --> repos["Firebase repositories"]
        vm --> sync["Connectivity and sync status"]
        vm --> previews["Household-scoped recipe previews"]
        workers["WorkManager and device queues"] --> repos
    end
    subgraph firebase["Firebase"]
        auth["Authentication"]
        db["Cloud Firestore and security rules"]
        storage["Cloud Storage and security rules"]
        functions["Cloud Functions"]
        messaging["Cloud Messaging"]
    end
    repos --> auth
    repos -->|"inventory, households, chat and ledger"| db
    repos -->|"incident photos and receipts"| storage
    repos -->|"recipes, manual debts and receipt corrections"| functions
    db -->|"notification triggers"| functions
    functions -->|"authorization and atomic quotas"| db
    functions --> messaging
    messaging -->|"push notifications"| android
    functions -->|"suggestions and recipe details"| spoonacular["Spoonacular"]
```

- Compose observes ViewModel state. ViewModels depend on repository interfaces.
  Repository implementations handle Firebase access and Firestore's local cache.
  WorkManager retries supported queued operations, such as manual debts or receipts.
- Firestore and Storage rules enforce client access. Cloud Functions additionally
  check authorization for callable operations. Recipe callables use a server-side
  Spoonacular key and separate atomic budgets for suggestions and details. Recipe
  previews store only IDs, titles, image URLs and the retrieval time on the device.
  Reconnecting keeps refresh explicit.
- Incident reports are shared in chat. The photo is uploaded to Storage before
  the app posts its reference to Firestore.
- The Groq adapter and its budget exist in the repository. Activation and callable
  wiring are tracked in [#602](https://github.com/ShareMate-Swent/sharemate/issues/602).
  See the [recipe contract](recipes/ingredient-normalization-v1.md).

Update this diagram in the same PR as a change to the component boundaries or
deployment surface. Preview the Mermaid block in GitHub.
