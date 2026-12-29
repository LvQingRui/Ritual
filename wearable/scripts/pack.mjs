import { execFileSync } from 'node:child_process'
import { createRequire } from 'node:module'
import { X509Certificate, verify } from 'node:crypto'
import { cpSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { homedir } from 'node:os'
import { dirname, resolve, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const require = createRequire(import.meta.url)
const { VelaUxBuilder, CompileMode } = require('aiot-toolkit')
// Use the sign callback supplied by the pinned AIoT-toolkit. Despite the API
// name, our callback invokes the local JDK via a pipe, with no remote service.
const Signer = require('@aiot-toolkit/aiotpack/lib/compiler/javascript/vela/utils/signature/Signer').default
const root = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const repo = dirname(root)
const mode = process.argv[2]
if (!['debug', 'release'].includes(mode)) throw Error('Choose debug or release')
const release = mode === 'release'
const stage = mkdtempSync(join(root, '.stage-'))
const jdk = name => process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', name) : name
try {
  const gradle = process.env.GRADLE_USER_HOME || join(homedir(), '.gradle')
  const builder = join(gradle, 'caches/modules-2/files-2.1/com.android.tools.build/builder/8.7.3')
  const jar = readdirSync(builder, { recursive: true }).find(f => f.endsWith('/builder-8.7.3.jar'))
  if (!jar) throw Error('Build the Android app first')
  execFileSync(jdk('javac'), ['-proc:none', '-cp', join(builder, jar), '-d', stage, join(root, 'scripts/LocalSigner.java')])
  const local = (op, input) => execFileSync(jdk('java'), ['-cp',stage,'LocalSigner',mode,op], { cwd: repo, input })
  const cert = new X509Certificate(local('cert'))
  const certificate = Buffer.from(cert.toString())
  let signatures = 0
  Signer.setRemoteCryptoSignFunction(data => {
    const signature = local('sign', data)
    if (!verify('RSA-SHA256', data, cert.publicKey, signature)) throw Error('Signature verification failed')
    signatures++
    return signature
  })

  cpSync(join(root,'src'), join(stage,'src'), { recursive: true })
  const config = join(stage,'src/manifest.json')
  const manifest = JSON.parse(readFileSync(config))
  if (!release) manifest.package += '.debug'
  writeFileSync(config, JSON.stringify(manifest,null,2))
  const pkg = JSON.parse(readFileSync(join(root,'package.json')))
  delete pkg.type
  writeFileSync(join(stage,'package.json'), JSON.stringify(pkg))
  process.chdir(stage)
  const compiler = new VelaUxBuilder()
  try {
    await compiler.build(stage, {
      mode: release ? CompileMode.PRODUCTION : CompileMode.DEVELOPMENT,
      signRequest: () => ({ certificate })
    })
  } finally {
    await compiler.dispose()
  }
  const files = readdirSync(join(stage,'dist')).filter(f => f.endsWith('.rpk'))
  if (files.length !== 1 || signatures === 0) throw Error('Expected one signed RPK')
  const rpk = join(stage,'dist',files[0])
  const packaged = JSON.parse(execFileSync('unzip',['-p',rpk,'manifest.json']))
  if (packaged.package !== manifest.package || !readFileSync(rpk).includes(cert.raw)) {
    throw Error('RPK identity mismatch')
  }
  mkdirSync(join(root,'dist'), { recursive: true })
  const output = manifest.package + '.' + mode + '.' + manifest.versionName + '.rpk'
  cpSync(rpk,join(root,'dist',output))
  console.log('dist/' + output, 'certificate SHA-256', cert.fingerprint256)
} finally {
  process.chdir(root)
  rmSync(stage,{recursive:true,force:true})
}
