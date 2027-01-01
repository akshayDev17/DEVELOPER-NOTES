# Monolith vs Microservices

> **Module question:** Should the application be deployed as one unit or as many?

🔙 [Back to Phase 1](../README.md)

## Monolithic architecture

- All modules of the code are packed into **one server application**.
  - "One server" may physically be many machines.
- **Complexity** of the module structure must be handled at development time and at run time.
  - A monolith handles this poorly.
  - The bigger the deployment, the harder it gets.
- **Every release is a release of everything**
  - Example: you add an Ads feature.
  - All earlier modules must be tested again before deploying.
- **Scaling is all or nothing**
  - More traffic → more instances of the server.
  - Each instance duplicates **every** feature, because the server *is* the application.
  - So it costs more money than needed.

## Microservices

- Split the application into **small applications (services)**.
  - Each runs on its own servers.
  - They call each other's APIs (for example REST) to serve a client request.
- **Lower deployment risk**
  - Example: an online shop with catalogue, web-view and profile services.
  - A catalogue update stays inside the catalogue, so only it needs testing.
- **Easier scaling**
  - Traffic rises on the catalogue → add instances of the catalogue only.
- **Team and technology freedom**
  - Different teams own different services.
  - Services may use different technologies, since they meet at their APIs.
- **Costs**
  - Deployment and architecture grow more complex with each service.
  - **Service discovery:** services need a way to find each other.
