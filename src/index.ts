// PayKesho production deployment is managed by Cloudflare Workers Builds.
import { DurableObject } from "cloudflare:workers";
import { forwardedHeaders, resolveRoute, type PortalId } from "./routing";
import { LENCO_TEST_PREFIX, handleLencoTest, lencoSettings } from "./lenco-test";

export interface Env {
  PAYKESHO_WEB: DurableObjectNamespace<PaykeshoWebContainer>;
  PAYKESHO_CLIENT: DurableObjectNamespace<PaykeshoClientContainer>;
  PAYKESHO_PAYMENT: DurableObjectNamespace<PaykeshoPaymentContainer>;
  PAYKESHO_MERCHANT: DurableObjectNamespace<PaykeshoMerchantContainer>;
  PAYKESHO_EMPLOYER: DurableObjectNamespace<PaykeshoEmployerContainer>;
  PAYKESHO_DB_URL: string;
  PAYKESHO_DB_USERNAME: string;
  PAYKESHO_DB_PASSWORD: string;
  PAYKESHO_ADMIN_EMAIL: string;
  PAYKESHO_ADMIN_PASSWORD: string;
  NOTIFICATION_SERVICE_URL?: string;
  FILE_SERVICE_URL?: string;
  RATE_LIMITING_ENABLED?: string;
  LENCO_API_BASE_URL?: string;
  LENCO_API_TOKEN: string;
  LENCO_ACCOUNT_ID: string;
  // "true" during the testing stage: payouts go to the built-in Lenco test double (no money moves).
  LENCO_TEST_MODE?: string;
  PAYKESHO_INTERNAL_TOKEN: string;
  PAYMENT_SERVICE_URL?: string;
  CLIENT_PORTAL_BASE_URL?: string;
  REMEMBER_ME_KEY?: string;
  GOOGLE_CLIENT_ID?: string;
  GOOGLE_CLIENT_SECRET?: string;
  FACEBOOK_CLIENT_ID?: string;
  FACEBOOK_CLIENT_SECRET?: string;
  PAYKESHO_OAUTH2_ENABLED?: string;
  PAYKESHO_OAUTH2_EXCLUDE?: string;
}

function paykeshoEnv(env: Env, profile: string): Record<string, string> {
  const optional: Record<string, string> = {};
  // Set to "" alongside PAYKESHO_OAUTH2_ENABLED=true to turn Google/Facebook sign-in on.
  if (env.PAYKESHO_OAUTH2_EXCLUDE !== undefined) {
    optional.PAYKESHO_OAUTH2_EXCLUDE = env.PAYKESHO_OAUTH2_EXCLUDE;
  }
  return {
    ...optional,
    SPRING_PROFILES_ACTIVE: profile,
    JAVA_OPTS: "-Xmx512m -Xms128m -XX:MaxMetaspaceSize=192m",
    PAYKESHO_DB_URL: env.PAYKESHO_DB_URL,
    PAYKESHO_DB_USERNAME: env.PAYKESHO_DB_USERNAME,
    PAYKESHO_DB_PASSWORD: env.PAYKESHO_DB_PASSWORD,
    NOTIFICATION_SERVICE_URL: env.NOTIFICATION_SERVICE_URL || "http://localhost:8085",
    FILE_SERVICE_URL: env.FILE_SERVICE_URL || "http://localhost:8086",
    RATE_LIMITING_ENABLED: env.RATE_LIMITING_ENABLED || "true",
    PAYKESHO_INTERNAL_TOKEN: env.PAYKESHO_INTERNAL_TOKEN || "",
    PAYMENT_SERVICE_URL: env.PAYMENT_SERVICE_URL || "http://localhost:8787/internal/payment",
    CLIENT_PORTAL_BASE_URL: env.CLIENT_PORTAL_BASE_URL || "",
    // Without a shared key each container signs remember-me cookies with a
    // random per-start key, which silently logs users out on every restart.
    REMEMBER_ME_KEY: env.REMEMBER_ME_KEY || "",
    PAYKESHO_OAUTH2_ENABLED: env.PAYKESHO_OAUTH2_ENABLED || "false",
    GOOGLE_CLIENT_ID: env.GOOGLE_CLIENT_ID || "",
    GOOGLE_CLIENT_SECRET: env.GOOGLE_CLIENT_SECRET || "",
    FACEBOOK_CLIENT_ID: env.FACEBOOK_CLIENT_ID || "",
    FACEBOOK_CLIENT_SECRET: env.FACEBOOK_CLIENT_SECRET || ""
  };
}

function backofficeEnv(env: Env): Record<string, string> {
  return {
    ...paykeshoEnv(env, "cloudflare"),
    PAYKESHO_ADMIN_EMAIL: env.PAYKESHO_ADMIN_EMAIL,
    PAYKESHO_ADMIN_PASSWORD: env.PAYKESHO_ADMIN_PASSWORD
  };
}

function paymentEnv(env: Env): Record<string, string> {
  return {
    ...paykeshoEnv(env, "cloudflare"),
    ...lencoSettings({
      testMode: env.LENCO_TEST_MODE,
      publicOrigin: new URL(env.PAYMENT_SERVICE_URL || "http://localhost:8787/internal/payment").origin,
      baseUrl: env.LENCO_API_BASE_URL,
      token: env.LENCO_API_TOKEN,
      accountId: env.LENCO_ACCOUNT_ID
    })
  };
}

function rewriteRequestForContainer(request: Request): Request {
  const publicUrl = new URL(request.url);
  const url = new URL(request.url);
  url.protocol = "http:";
  url.host = "container";
  return new Request(url, {
    method: request.method,
    headers: forwardedHeaders(publicUrl, request.headers),
    body: request.body,
    redirect: "manual"
  });
}

async function waitForContainerPort(
  container: NonNullable<DurableObjectState["container"]>,
  portNumber: number,
  healthPath: string,
  envVars: Record<string, string>
): Promise<void> {
  await container.setInactivityTimeout(10 * 60 * 1000);

  let containerFailure: unknown;

  if (!container.running) {
    container.start({ env: envVars, enableInternet: true });
    void container.monitor().catch((error) => {
      containerFailure = error;
      console.error("PayKesho container monitor error", error);
    });
  }

  const port = container.getTcpPort(portNumber);
  let lastError: unknown;

  const readStartupLog = async (): Promise<string> => {
    if (!container.running) return "";
    try {
      const process = await container.exec([
        "sh",
        "-c",
        "if [ -f /tmp/paykesho-startup.log ]; then tail -120 /tmp/paykesho-startup.log; fi"
      ]);
      const output = await process.output();
      const decoder = new TextDecoder();
      return decoder.decode(output.stdout) + decoder.decode(output.stderr);
    } catch {
      return "";
    }
  };

  // Cloudflare's direct Container API returns from start() before the
  // application is ready. Poll the real Spring Boot health endpoint.
  for (let attempt = 0; attempt < 120; attempt++) {
    if (containerFailure) {
      throw new Error("PayKesho container exited during startup", { cause: containerFailure });
    }
    if (attempt === 15 || attempt === 30) {
      const startupLog = await readStartupLog();
      if (startupLog.includes("APPLICATION FAILED TO START")
        || startupLog.includes("Error starting ApplicationContext")
        || startupLog.includes("Exception in thread")) {
        throw new Error("PayKesho Spring Boot startup failed", {
          cause: new Error(startupLog.slice(-6000))
        });
      }
    }
    try {
      const response = await port.fetch(`http://container${healthPath}`, {
        signal: AbortSignal.timeout(1000)
      });
      if (response.ok) {
        await response.body?.cancel();
        return;
      }
      await response.body?.cancel();
      lastError = new Error(`Health check returned ${response.status}`);
    } catch (error) {
      lastError = error;
    }
    await scheduler.wait(1000);
  }

  if (containerFailure) {
    throw new Error("PayKesho container exited during startup", { cause: containerFailure });
  }

  const startupLog = await readStartupLog();
  if (startupLog) {
    throw new Error(
      `Container did not become ready on port ${portNumber} within 120 seconds`,
      { cause: new Error(startupLog.slice(-6000)) }
    );
  }

  throw new Error(
    `Container did not become ready on port ${portNumber} within 120 seconds`,
    { cause: lastError }
  );
}

abstract class PaykeshoDirectContainer extends DurableObject<Env> {
  private starting?: Promise<void>;

  abstract readonly port: number;
  abstract readonly healthPath: string;
  abstract buildEnv(env: Env): Record<string, string>;

  async fetch(request: Request): Promise<Response> {
    const container = this.ctx.container;
    if (!container) {
      return Response.json(
        { ok: false, error: "container_unavailable" },
        { status: 503 }
      );
    }

    this.starting ??= waitForContainerPort(
      container,
      this.port,
      this.healthPath,
      this.buildEnv(this.env)
    ).finally(() => {
      this.starting = undefined;
    });

    await this.starting;

    return container.getTcpPort(this.port).fetch(
      rewriteRequestForContainer(request)
    );
  }
}

export class PaykeshoWebContainer extends PaykeshoDirectContainer {
  readonly port = 8080;
  readonly healthPath = "/admin/actuator/health";
  buildEnv(env: Env) {
    return backofficeEnv(env);
  }
}

export class PaykeshoPaymentContainer extends PaykeshoDirectContainer {
  readonly port = 8084;
  readonly healthPath = "/actuator/health/liveness";
  buildEnv(env: Env) {
    return paymentEnv(env);
  }
}

export class PaykeshoClientContainer extends PaykeshoDirectContainer {
  readonly port = 8080;
  readonly healthPath = "/actuator/health/liveness";
  buildEnv(env: Env) {
    return paykeshoEnv(env, "cloudflare");
  }
}

export class PaykeshoMerchantContainer extends PaykeshoDirectContainer {
  readonly port = 8080;
  readonly healthPath = "/merchant/actuator/health/liveness";
  buildEnv(env: Env) {
    return paykeshoEnv(env, "cloudflare");
  }
}

export class PaykeshoEmployerContainer extends PaykeshoDirectContainer {
  readonly port = 8080;
  readonly healthPath = "/employer/actuator/health/liveness";
  buildEnv(env: Env) {
    return paykeshoEnv(env, "cloudflare");
  }
}

function namespaceFor(env: Env, portal: PortalId): DurableObjectNamespace<PaykeshoDirectContainer> {
  switch (portal) {
    case "payment": return env.PAYKESHO_PAYMENT;
    case "backoffice": return env.PAYKESHO_WEB;
    case "merchant": return env.PAYKESHO_MERCHANT;
    case "employer": return env.PAYKESHO_EMPLOYER;
    case "client": return env.PAYKESHO_CLIENT;
  }
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname === LENCO_TEST_PREFIX || url.pathname.startsWith(LENCO_TEST_PREFIX + "/")) {
      return handleLencoTest(request, env.LENCO_TEST_MODE);
    }
    const route = resolveRoute(url.pathname);
    if (route.kind === "blocked") {
      return new Response("Not found", { status: 404, headers: { "cache-control": "no-store" } });
    }

    const containerId = route.portal;
    try {
      const namespace = namespaceFor(env, route.portal);
      let forwarded = request;
      if (route.pathname !== url.pathname) {
        const rewritten = new URL(request.url);
        rewritten.pathname = route.pathname;
        forwarded = new Request(rewritten.toString(), request);
      }
      return await namespace.getByName(containerId).fetch(forwarded);
    } catch (error) {
      console.error(`PayKesho ${containerId} container request failed`, error);
      return Response.json({
        ok: false,
        service: `paykesho-${containerId}`,
        error: "container_request_failed",
        message: error instanceof Error
          ? (error.cause instanceof Error
            ? `${error.message}: ${error.cause.message}${"exitCode" in error.cause ? ` (exitCode=${String(error.cause.exitCode)})` : ""}`
            : error.message)
          : String(error)
      }, {
        status: 503,
        headers: { "cache-control": "no-store" }
      });
    }
  }
};
