import openapiTS, { astToString } from "openapi-typescript";
import { readFile, writeFile } from "node:fs/promises";
const schema=new URL("../../docs/openapi.json",import.meta.url);
const output=new URL("../../frontend/src/api.generated.ts",import.meta.url);
const source=astToString(await openapiTS(schema));
if(process.argv.includes("--write")){await writeFile(output,source);}
else if(await readFile(output,"utf8")!==source){throw new Error("Generated API types differ. Run npm --prefix tools/api-contract run generate.");}
console.log("PASS: Java OpenAPI to TypeScript contract.");
