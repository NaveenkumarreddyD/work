pipeline {
    agent any
    options {
        skipDefaultCheckout()
        timeout(time: 5, unit: 'MINUTES')
    }
    stages {
        stage('Look Up DEV Proxy URL') {
            steps {
                withCredentials([string(credentialsId: 'konnect-cicd-dev-token',
                                        variable: 'DECK_KONNECT_TOKEN')]) {
                    sh '''#!/usr/bin/env bash
set +x
set -euo pipefail
curl --silent --show-error --fail --max-time 30 \
  --header "Authorization: Bearer $DECK_KONNECT_TOKEN" \
  'https://us.api.konghq.com/v2/control-planes/da45d175-3407-42b9-b8a5-74cbbaa2e488' |
jq -er '
  if .name != "spire-dev" then error("Unexpected control plane")
  elif (.config.proxy_urls | type) != "array" then error("Proxy URL field unavailable")
  elif (.config.proxy_urls | length) == 0 then "No proxy URLs registered for spire-dev."
  else .config.proxy_urls[] | "\\(.protocol)://\\(.host):\\(.port)"
  end'
'''
                }
            }
        }
    }
}
