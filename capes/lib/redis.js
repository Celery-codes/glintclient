// The service's database: a Redis reached over HTTPS (Upstash's REST interface, which is
// what Vercel's Redis integrations provide). Small on purpose: one request per call, or
// one for a whole batch of commands.
//
// The address and token come from the environment. Vercel's Upstash integration sets
// `KV_REST_API_URL`/`KV_REST_API_TOKEN`; Upstash's own names are accepted too.

function endpoint() {
  const url = process.env.KV_REST_API_URL || process.env.UPSTASH_REDIS_REST_URL;
  const token = process.env.KV_REST_API_TOKEN || process.env.UPSTASH_REDIS_REST_TOKEN;
  if (!url || !token) throw new Error("The cape database is not configured (KV_REST_API_URL and KV_REST_API_TOKEN).");
  return { url: url.replace(/\/+$/, ""), token };
}

async function post(path, body) {
  const { url, token } = endpoint();
  const response = await fetch(url + path, {
    method: "POST",
    headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
    body: JSON.stringify(body),
  });
  let answer;
  try {
    answer = await response.json();
  } catch {
    throw new Error(`The cape database answered ${response.status} with something that is not JSON.`);
  }
  if (!response.ok) throw new Error(`The cape database answered ${response.status}: ${answer?.error ?? "no reason given"}`);
  return answer;
}

/** Run one command, such as `command("GET", "key")`, and return its result. */
export async function command(...args) {
  const answer = await post("", args);
  if (answer.error) throw new Error(`The cape database refused ${args[0]}: ${answer.error}`);
  return answer.result;
}

/** Run several commands in one request; returns their results in order. */
export async function pipeline(commands) {
  if (commands.length === 0) return [];
  const answers = await post("/pipeline", commands);
  return answers.map((answer, i) => {
    if (answer.error) throw new Error(`The cape database refused ${commands[i][0]}: ${answer.error}`);
    return answer.result;
  });
}
