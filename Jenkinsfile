// Build one API from a trusted SCM branch and preview its job-specific DEV or UAT changes.
pipeline {
    agent any
    parameters {
        string(name: 'API_FOLDER', defaultValue: 'apis/billing/payments', description: 'Repository folder: apis/<domain>/<api>')
    }
    options {
        disableConcurrentBuilds()
        timeout(time: 10, unit: 'MINUTES')
    }
    stages {
        stage('Resolve API and job target') {
            steps {
                script {
                    // Fixed Jenkins job names keep the destination out of build parameters.
                    def targets = [
                        'Test-Kong-DEV-Connection': 'dev',
                        'Preview-Kong-DEV': 'dev',
                        'Preview-Kong-UAT': 'uat'
                    ]
                    def target = targets[env.JOB_BASE_NAME]
                    if (!target) {
                        error("No preview environment configured for job ${env.JOB_BASE_NAME}")
                    }
                    env.CONTROL_PLANE = "spire-${target}"
                    env.TOKEN_CREDENTIAL = "konnect-cicd-${target}-token"
                    def folder = params.API_FOLDER.trim()
                    def slug = '[a-z0-9]+(?:-[a-z0-9]+)*'
                    if (!(folder ==~ "apis/${slug}/${slug}")) {
                        error('Expected apis/<domain>/<api> using lowercase letters, digits and single hyphens')
                    }
                    def parts = folder.tokenize('/')
                    env.CONTRACT = "${folder}/openapi.yaml"
                    env.ENV_PATCH = "environments/nonprod/${target}/apis/${parts[1]}/${parts[2]}.yaml"
                    env.API_NAME = "${parts[1]}-${parts[2]}"
                    env.OWNER_TAG = "owner-${env.API_NAME}"
                    env.ARTIFACT_DIR = "build/${target}/${parts[1]}/${parts[2]}"
                    if (!fileExists(env.CONTRACT) || !fileExists(env.ENV_PATCH)) {
                        error("Missing contract or ${target} configuration for ${folder}")
                    }
                    echo "Selected ${folder} for ${env.CONTROL_PLANE} with tag ${env.OWNER_TAG}"
                }
                sh '''
                    set -eu
                    for contract in apis/*/*/openapi.yaml; do
                        folder=${contract%/openapi.yaml}
                        domain=${folder%/*}
                        if [ "${domain##*/}-${folder##*/}" = "$API_NAME" ] && [ "$contract" != "$CONTRACT" ]; then
                            echo "Ambiguous Kong name $API_NAME also used by $contract" >&2
                            exit 1
                        fi
                    done
                '''
            }
        }
        stage('Download and verify decK') {
            steps {
                dir('.tools') {
                    deleteDir()
                    sh '''
                        set -eu
                        curl -fsSL --retry 3 -o deck.tar.gz \
                          https://github.com/Kong/deck/releases/download/v1.70.0/deck_1.70.0_linux_amd64.tar.gz
                        echo '699efa3af4d00f7ab697a5cbb6d08cf349bf0f3840f9f087a4bf93679988ebf0  deck.tar.gz' | sha256sum -c -
                        tar -xzf deck.tar.gz
                        ./deck version
                    '''
                }
            }
        }
        stage('Generate Kong configuration') {
            steps {
                sh '''
                    set -eu
                    mkdir -p "$ARTIFACT_DIR"
                    # Keep relative OpenAPI references relative to the original contract.
                    spec=$(mktemp "${CONTRACT%/*}/.jenkins-openapi.XXXXXX")
                    trap 'rm -f "$spec"' EXIT
                    .tools/deck file patch -s "$CONTRACT" --selector '$' --value 'x-kong-name:"'"$API_NAME"'"' -o "$spec"
                    .tools/deck file openapi2kong --uuid-base "$API_NAME" --select-tag "$OWNER_TAG" -s "$spec" -o "$ARTIFACT_DIR/generated.yaml"
                '''
            }
        }
        stage('Render and validate environment configuration') {
            steps {
                sh '''
                    set -eu
                    .tools/deck file patch "$ENV_PATCH" -s "$ARTIFACT_DIR/generated.yaml" -o "$ARTIFACT_DIR/kong.yaml"
                    .tools/deck file validate "$ARTIFACT_DIR/kong.yaml"
                '''
                archiveArtifacts artifacts: "${env.ARTIFACT_DIR}/kong.yaml", fingerprint: true
            }
        }
        stage('Preview scoped Konnect changes') {
            steps {
                withCredentials([string(credentialsId: env.TOKEN_CREDENTIAL, variable: 'DECK_KONNECT_TOKEN')]) {
                    sh '''
                        set +x
                        .tools/deck gateway diff "$ARTIFACT_DIR/kong.yaml" --konnect-addr https://us.api.konghq.com --konnect-control-plane-name "$CONTROL_PLANE" --select-tag "$OWNER_TAG"
                    '''
                }
            }
        }
    }
}
